package local.aygobridge;
import java.io.*;
import java.util.function.*;
import java.nio.charset.StandardCharsets;

final class Rfb {
    interface Panel {
        int[] pixels();
        void press(int x,int y);
        /** Every pointer event: 0 down, 1 up, 2 move, as in MotionEvent. */
        default void touch(int action,int x,int y){if(action==0)press(x,y);}
        /** The head unit's driving status, 0-3; 3 means the car reports it is moving. */
        default void driveMode(int mode){}
    }
    static void send(DataOutputStream out, int type, int... words)throws IOException {
        out.writeByte(128);out.writeByte(type);out.writeShort(words.length*4);
        for(int word:words)out.writeInt(word);
        out.flush();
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
        out.writeShort(800);out.writeShort(480);
        out.write(new byte[]{32,24,0,1,0,-1,0,-1,0,-1,16,8,0,0,0,0});
        out.writeInt(10);out.writeBytes("AygoBridge");out.flush();
        int bytes=4;boolean be=false,down=false,configured=false,shown=false,context=false;
        byte[] row=new byte[3200];
        while(true){
            int cmd=in.read();if(!shown)log.accept("RFB message "+cmd);if(cmd<0)return;
            switch(cmd){
            case 0:{
                byte[] f=new byte[19];in.readFully(f);
                bytes=(f[3]&255)/8;be=f[5]!=0;
                if((f[3]!=32&&f[3]!=16)||f[6]!=1||f[15]!=0||
                  (bytes==2?(f[13]!=11||f[14]!=5):(f[13]!=16||f[14]!=8)))
                    throw new IOException("Unsupported pixel format");
                break;}
            case 2:{
                in.readByte();int n=in.readUnsignedShort();
                if(n>512)throw new IOException("Encoding list too long");
                context=false;
                for(int i=0;i<n;i++){
                    int encoding=in.readInt();
                    if(encoding==-524)context=true;
                    if(encoding!=-523||configured)continue;
                    send(out,1,0x01000000,0x00000000,0x00000000);
                    send(out,3,0x656e4742,0x656e4742,0,0,0,8,257);
                    configured=true;
                }
                break;}
            case 3:{
                in.readByte();int x=in.readUnsignedShort(),y=in.readUnsignedShort();
                int w=Math.min(800-x,in.readUnsignedShort()),h=Math.min(480-y,in.readUnsignedShort());
                if(w<=0||h<=0)throw new IOException("Empty rectangle");
                if(shown)try{Thread.sleep(110);}catch(InterruptedException e){return;}
                int[] frame=panel.pixels();
                out.writeInt(context?2:1);
                if(context){
                    out.writeInt(0);out.writeShort(800);out.writeShort(480);out.writeInt(-524);
                    // The MirrorLink context must carry the launched entry's application ID (2, the
                    // AygoBridge content app), not 1 (the VNC "Display" advertisement). The head unit
                    // waits on this (m_contextWaitApplicationID) and paints nothing until it matches.
                    out.writeInt(2);out.writeInt(0);out.writeInt(0x00000000);
                    out.writeInt(0);out.writeInt(0);
                }
                out.writeShort(x);out.writeShort(y);out.writeShort(w);out.writeShort(h);out.writeInt(0);
                for(int j=y;j<y+h;j++){
                    int p=0;
                    for(int i=x;i<x+w;i++){
                        int c=frame[j*800+i]&0xffffff;
                        if(bytes==2)c=((c>>8)&0xf800)|((c>>5)&0x7e0)|((c>>3)&31);
                        for(int k=0;k<bytes;k++)row[p++]=(byte)(c>>>((be?bytes-1-k:k)*8));
                    }
                    out.write(row,0,p);
                }
                out.flush();
                if(!shown)log.accept("First frame sent");
                shown=true;break;}
            case 4:in.readFully(new byte[7]);break;
            case 5:{
                boolean pressed=(in.readUnsignedByte()&1)!=0;
                int x=in.readUnsignedShort(),y=in.readUnsignedShort();
                if(x<800&&y<480&&(pressed||down))panel.touch(pressed?(down?2:0):1,x,y);
                else if(down&&!pressed)panel.touch(1,Math.min(x,799),Math.min(y,479));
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
                    send(out,11,0x14000000|(mode<<16));
                    // Keep the link open in every driving mode. The panel decides which apps the car
                    // may open while moving (only the driving apps), instead of the whole screen going dark.
                    panel.driveMode(mode);
                    if(mode==3)log.accept("Car reports moving: driving apps only");
                    else log.accept("Driving mode "+mode);
                    break;
                }
                in.readFully(new byte[length]);
                if(type==0){send(out,0);return;}
                if(type==16){log.accept("Display blocked by head unit");return;}
                break;}
            default:throw new IOException("Unsupported RFB message "+cmd);
            }
        }
    }
}


