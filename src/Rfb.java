package local.aygobridge;
import java.io.*;
import java.util.Arrays;
import java.util.function.*;
import java.nio.charset.StandardCharsets;

final class Rfb {
    interface Panel {
        /** The current picture. A changed picture is a new array, never the same one drawn over. */
        int[] pixels();
        void press(int x,int y);
        /** Every pointer event: 0 down, 1 up, 2 move, as in MotionEvent. */
        default void touch(int action,int x,int y){if(action==0)press(x,y);}
        /** The head unit's driving status, 0-3; 3 means the car reports it is moving. */
        default void driveMode(int mode){}
    }
    static final int W=800,H=480;
    static final int RAW=0,DESKTOP_SIZE=-223,MIRRORLINK=-523,CONTEXT=-524,RLE=-525;

    static void send(DataOutputStream out, int type, int... words)throws IOException {
        out.writeByte(128);out.writeByte(type);out.writeShort(words.length*4);
        for(int word:words)out.writeInt(word);
        out.flush();
    }

    /** How pictures go over the wire. */
    static final class Format {
        int bytes=4;
        boolean bigEndian,context,rle;
    }

    /**
     * Sends the pictures the head unit asks for from a thread of its own, so that touches are read
     * while a picture is on its way. An incremental request is answered once something has changed,
     * with only the changed parts.
     */
    static final class Sender extends Thread {
        /** At most 30 pictures a second. The head unit has one slow processor for everything. */
        static final long GAP=1000000000L/30;
        /** A still picture gets a tiny update this often, so a quiet link is not taken for a dead one. */
        static final long IDLE=5000000000L;
        static final long REPORT=10000000000L;
        /** Changed areas with fewer unchanged rows than this between them go as one rectangle. */
        static final int ROW_GAP=24,MAX_AREAS=4;

        private final InputStream in;
        private final DataOutputStream out;
        private final Panel panel;
        private final Consumer<String> log;
        private final Format format=new Format();
        private boolean asked,whole,closed;
        private int askX,askY,askW,askH;
        private long askedAt;
        volatile boolean shown;

        // Only this thread uses the rest.
        private int[] source,had=new int[W*H],now=new int[W*H];
        private boolean hadAny;
        private final byte[] wire=new byte[W*H*4+4096];
        private int at;
        private long lastSend,reportFrom=System.nanoTime(),reportBytes,phoneTime,linkTime,carTime;
        private int reportFrames;

        Sender(InputStream in,DataOutputStream out,Panel panel,Consumer<String> log){
            super("Car picture");
            this.in=in;this.out=out;this.panel=panel;this.log=log;
            setDaemon(true);setPriority(MAX_PRIORITY);
        }

        synchronized void format(Consumer<Format> change){change.accept(format);whole=true;}

        synchronized void ask(boolean incremental,int x,int y,int w,int h){
            // Another area than last time may still hold old changes, so do not wait for a new one.
            if(askX!=x||askY!=y||askW!=w||askH!=h)whole=true;
            askX=x;askY=y;askW=w;askH=h;
            if(!incremental)whole=true;
            if(!asked){asked=true;askedAt=System.nanoTime();}
            notifyAll();
        }

        synchronized void end(){closed=true;notifyAll();}

        @Override public void run(){
            try{while(answer());}
            catch(IOException e){
                log.accept("Picture stopped: "+e.getMessage());
                try{in.close();}catch(IOException ignored){}
            }catch(InterruptedException e){Thread.currentThread().interrupt();}
        }

        /** Waits for a request and something to show, and sends it. False when the session is over. */
        private boolean answer()throws IOException,InterruptedException {
            boolean all,context,bigEndian,rle;int bytes,x,y,w,h;long since;
            synchronized(this){
                while(true){
                    if(closed)return false;
                    if(!asked){wait();continue;}
                    long t=System.nanoTime(),early=lastSend+GAP-t;
                    if(shown&&early>0){wait(early/1000000+1);continue;}
                    if(whole||!hadAny||panel.pixels()!=source||t-Math.max(lastSend,askedAt)>IDLE)break;
                    wait(8); // The panel has no signal for a new picture, and looking is nearly free.
                }
                all=whole||!hadAny;context=format.context&&all;rle=format.rle;
                bytes=format.bytes;bigEndian=format.bigEndian;
                x=askX;y=askY;w=askW;h=askH;since=askedAt;
                asked=whole=false;
            }
            long start=System.nanoTime();
            int[] frame=panel.pixels();
            for(int i=0;i<now.length;i++){
                int c=frame[i];
                now[i]=bytes==2?c>>8&0xf800|c>>5&0x7e0|c>>3&31:c&0xffffff;
            }
            int[][] areas=all?new int[][]{{x,y,w,h}}:changes(had,now,x,y,w,h);
            source=frame;
            if(areas.length==0){
                if(start-Math.max(lastSend,since)<=IDLE){
                    // The new picture looks the same. The request still stands.
                    synchronized(this){if(!asked){asked=true;askedAt=since;}}
                    return true;
                }
                areas=new int[][]{{x,y,Math.min(8,w),1}};
            }
            at=0;
            int32(areas.length+(context?1:0)); // Message type 0, padding and the number of rectangles.
            if(context){
                int32(0);int32(W<<16|H);int32(CONTEXT);
                // The MirrorLink context must carry the launched entry's application ID (2, the
                // AygoBridge content app), not 1 (the VNC "Display" advertisement). The head unit
                // waits on this (m_contextWaitApplicationID) and paints nothing until it matches.
                int32(2);int32(0);int32(0);int32(0);int32(0);
            }
            for(int[] a:areas)area(a[0],a[1],a[2],a[3],bytes,bigEndian,rle&&bytes==2&&!bigEndian);
            // The head unit now has these areas. Outside them nothing changed, or it did not ask.
            for(int[] a:areas)for(int r=a[1];r<a[1]+a[3];r++)System.arraycopy(now,r*W+a[0],had,r*W+a[0],a[2]);
            hadAny=true;
            long made=System.nanoTime();
            synchronized(out){out.write(wire,0,at);out.flush();}
            long sent=System.nanoTime();
            if(!shown)log.accept("First frame sent");
            shown=true;
            report(start,made,sent,since);
            lastSend=start;
            return true;
        }

        private void report(long start,long made,long sent,long since){
            reportFrames++;reportBytes+=at;phoneTime+=made-start;linkTime+=sent-made;
            // From the start of a picture until the head unit asks for the next one. It does so when it
            // reaches the last rectangle, so this includes its own work on the picture before.
            carTime+=Math.max(0,since-lastSend);
            long span=sent-reportFrom;
            if(span<REPORT)return;
            if(reportFrames>5)log.accept(String.format(java.util.Locale.ROOT,
                "Picture: %.1f a second, %d KB each, phone %d ms, sending %d ms, car asks after %d ms",
                reportFrames*1e9/span,reportBytes/reportFrames/1024,phoneTime/reportFrames/1000000,
                linkTime/reportFrames/1000000,carTime/reportFrames/1000000));
            reportFrom=sent;reportFrames=0;reportBytes=phoneTime=linkTime=carTime=0;
        }

        /** The changed areas within x,y,w,h, from top to bottom, each as {x,y,width,height}. */
        static int[][] changes(int[] had,int[] now,int x,int y,int w,int h){
            int[][] found=new int[MAX_AREAS][];
            int n=0,left=0,right=0,top=-1,bottom=0;
            for(int r=y;r<=y+h;r++){
                int a=0,b=-1;
                if(r<y+h){
                    a=r*W+x;b=a+w-1;
                    while(a<=b&&had[a]==now[a])a++;
                    while(b>a&&had[b]==now[b])b--;
                }
                boolean changed=a<=b;
                if(top>=0&&(r==y+h||changed&&r-bottom>ROW_GAP&&n<MAX_AREAS-1)){
                    found[n++]=new int[]{left,top,right-left+1,bottom-top+1};
                    top=-1;
                }
                if(!changed)continue;
                a-=r*W;b-=r*W;
                if(top<0){top=r;left=a;right=b;}
                left=Math.min(left,a);right=Math.max(right,b);bottom=r;
            }
            return Arrays.copyOf(found,n);
        }

        private void int32(int v){
            wire[at++]=(byte)(v>>>24);wire[at++]=(byte)(v>>>16);wire[at++]=(byte)(v>>>8);wire[at++]=(byte)v;
        }

        private void area(int x,int y,int w,int h,int bytes,boolean bigEndian,boolean rle){
            int32(x<<16|y);int32(w<<16|h);
            int body=at+4;
            if(rle){
                int32(RLE);
                if(runs(x,y,w,h,body+w*h*bytes))return;
                at=body-4;
            }
            int32(RAW);
            for(int r=y;r<y+h;r++)for(int i=r*W+x,to=i+w;i<to;i++)
                for(int k=0;k<bytes;k++)wire[at++]=(byte)(now[i]>>>((bigEndian?bytes-1-k:k)*8));
        }

        /**
         * MirrorLink run-length encoding: each row is a 16-bit count of runs, then for each run the
         * 16-bit colour, low byte first, and the length minus one. False when raw is not larger.
         */
        private boolean runs(int x,int y,int w,int h,int limit){
            for(int r=y;r<y+h;r++){
                int count=0,head=at;at+=2;
                for(int i=r*W+x,to=i+w;i<to;count++){
                    int c=now[i],from=i++;
                    while(i<to&&now[i]==c&&i-from<256)i++;
                    wire[at++]=(byte)c;wire[at++]=(byte)(c>>8);wire[at++]=(byte)(i-from-1);
                }
                wire[head]=(byte)(count>>8);wire[head+1]=(byte)count;
                if(at>=limit)return false;
            }
            return true;
        }
    }

    static void session(InputStream input,OutputStream output,Panel panel, Consumer<String> log)throws IOException {
        DataInputStream in=new DataInputStream(new BufferedInputStream(input));
        DataOutputStream out=new DataOutputStream(new BufferedOutputStream(output));
        out.writeBytes("RFB 003.008\n");out.flush();
        byte[] version=new byte[12];in.readFully(version);
        String v=new String(version,StandardCharsets.US_ASCII);
        if(!v.matches("RFB 003\\.00[378]\n"))throw new IOException("Unknown RFB version");
        if(v.contains("003.003"))out.writeInt(1);
        else {
            out.writeShort(257);out.flush();
            if(in.readUnsignedByte()!=1)throw new IOException("Unsupported RFB negotiation");
            if(v.contains("003.008"))out.writeInt(0);
        }
        out.flush();in.readUnsignedByte();
        out.writeShort(W);out.writeShort(H);
        out.write(new byte[]{32,24,0,1,0,-1,0,-1,0,-1,16,8,0,0,0,0});
        out.writeInt(10);out.writeBytes("AygoBridge");out.flush();
        Sender sender=new Sender(input,out,panel,log);
        sender.start();
        try{read(in,out,panel,log,sender);}
        finally{sender.end();}
    }

    private static void read(DataInputStream in,DataOutputStream out,Panel panel,Consumer<String> log,Sender sender)throws IOException {
        boolean down=false,configured=false;
        while(true){
            int cmd=in.read();if(!sender.shown)log.accept("RFB message "+cmd);if(cmd<0)return;
            switch(cmd){
            case 0:{
                byte[] f=new byte[19];in.readFully(f);
                int bytes=(f[3]&255)/8;boolean be=f[5]!=0;
                if((f[3]!=32&&f[3]!=16)||f[6]!=1||f[15]!=0||
                  (bytes==2?(f[13]!=11||f[14]!=5):(f[13]!=16||f[14]!=8)))
                    throw new IOException("Unsupported pixel format");
                sender.format(s->{s.bytes=bytes;s.bigEndian=be;});
                break;}
            case 2:{
                in.readByte();int n=in.readUnsignedShort();
                if(n>512)throw new IOException("Encoding list too long");
                boolean context=false,mirrorLink=false,rle=false;
                for(int i=0;i<n;i++){
                    int encoding=in.readInt();
                    if(encoding==CONTEXT)context=true;
                    if(encoding==MIRRORLINK)mirrorLink=true;
                    if(encoding==RLE)rle=true;
                }
                // The Aygo's 0810 firmware does not list run-length encoding, but it does decode it
                // (QTmRfbClient::framebufferUpdate goes by the rectangle's own encoding number).
                boolean c=context,r=rle||context&&mirrorLink;
                sender.format(s->{s.context=c;s.rle=r;});
                if(mirrorLink&&!configured)synchronized(out){
                    send(out,1,0x01000000,0x00000000,0x00000000);
                    send(out,3,0x656e4742,0x656e4742,0,0,0,8,257);
                    configured=true;
                }
                break;}
            case 3:{
                boolean incremental=in.readUnsignedByte()!=0;
                int x=in.readUnsignedShort(),y=in.readUnsignedShort();
                int w=Math.min(W-x,in.readUnsignedShort()),h=Math.min(H-y,in.readUnsignedShort());
                if(w<=0||h<=0)throw new IOException("Empty rectangle");
                sender.ask(incremental,x,y,w,h);
                break;}
            case 4:in.readFully(new byte[7]);break;
            case 5:{
                boolean pressed=(in.readUnsignedByte()&1)!=0;
                int x=in.readUnsignedShort(),y=in.readUnsignedShort();
                if(x<W&&y<H&&(pressed||down))panel.touch(pressed?(down?2:0):1,x,y);
                else if(down&&!pressed)panel.touch(1,Math.min(x,W-1),Math.min(y,H-1));
                down=pressed;break;}
            case 6:{
                in.readFully(new byte[3]);int n=in.readInt();
                if(n<0||n>65536)throw new IOException("Clipboard ignored");
                in.readFully(new byte[n]);break;}
            case 128:{
                int type=in.readUnsignedByte();
                int length=in.readUnsignedShort();
                if(type==12){
                    if(length!=4)throw new IOException("Malformed device status");
                    int mode=(in.readInt()>>>16)&3;
                    synchronized(out){send(out,11,0x14000000|(mode<<16));}
                    // Keep the link open in every driving mode. The panel decides which apps the car
                    // may open while moving (only the driving apps), instead of the whole screen going dark.
                    panel.driveMode(mode);
                    if(mode==3)log.accept("Car reports moving: driving apps only");
                    else log.accept("Driving mode "+mode);
                    break;
                }
                in.readFully(new byte[length]);
                if(type==0){synchronized(out){send(out,0);}return;}
                if(type==16){log.accept("Display blocked by head unit");return;}
                break;}
            default:throw new IOException("Unsupported RFB message "+cmd);
            }
        }
    }
}
