package local.aygobridge;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
/** Plays the car's part of the sound link, as read from the firmware: one byte out, RTP back, port closed. */
final class SoundCheck {
    static String soap(int port,String action,String id)throws IOException{
        try(Socket s=new Socket("127.0.0.1",port)){
            s.setSoTimeout(2500);
            String body="<AppID>"+id+"</AppID><ProfileID>0</ProfileID>";
            s.getOutputStream().write(("POST /TmApplicationServer HTTP/1.1\r\nHost: 127.0.0.1\r\nSOAPAction: \""+Link.SERVICE+Link.types[0]+":1#"+action+"\"\r\nContent-Length: "+body.length()+"\r\n\r\n"+body).getBytes(StandardCharsets.US_ASCII));
            ByteArrayOutputStream all=new ByteArrayOutputStream();byte[] buf=new byte[4096];
            for(int n;(n=s.getInputStream().read(buf))>0;)all.write(buf,0,n);
            return all.toString("UTF-8");
        }
    }
    static void run()throws Exception{
        InetAddress ip=InetAddress.getByName("127.0.0.1");
        CountDownLatch stopped=new CountDownLatch(1),closed=new CountDownLatch(1);
        int[] opened={0};
        Sound.Source ramp=new Sound.Source(){
            public InputStream open(){
                opened[0]++;
                return new InputStream(){
                    int at;
                    // Samples count up, little endian, in about real time.
                    public int read(){int sample=at/2,b=(at++&1)==0?sample:sample>>8;return b&255;}
                    public int read(byte[] b,int off,int len){
                        try{Thread.sleep(6);}catch(InterruptedException e){Thread.currentThread().interrupt();}
                        for(int i=0;i<len;i++)b[off+i]=(byte)read();
                        return len;
                    }
                    public void close(){closed.countDown();}
                };
            }
            public void stopped(){stopped.countDown();}
        };
        try(Link l=new Link(ip,32,t->{},new Rfb.Panel(){public int[] pixels(){return new int[800*480];}public void press(int x,int y){}})){
            l.speaker=ramp;
            int port=l.start(null,false);
            ProtocolCheck.check(soap(port,"GetApplicationList","*").contains("<protocolID>RTP</protocolID>"));
            // Nobody gets the sound before the car has launched the app.
            try(DatagramSocket early=new DatagramSocket(0,ip)){
                early.setSoTimeout(300);early.send(new DatagramPacket(new byte[]{1},1,ip,l.sound.port()));
                try{early.receive(new DatagramPacket(new byte[1500],1500));throw new IOException("Sound before launch");}catch(SocketTimeoutException expected){}
            }
            ProtocolCheck.check(soap(port,"LaunchApplication","0x00000002").contains("VNC://127.0.0.1:"+l.rfb.getLocalPort()));
            ProtocolCheck.check(soap(port,"LaunchApplication","0x00000003").contains("RTP://127.0.0.1:"+l.sound.port()));
            try(DatagramSocket car=new DatagramSocket(0,ip)){
                car.setSoTimeout(2000);car.send(new DatagramPacket(new byte[]{1},1,ip,l.sound.port()));
                int next=-1;long time=0;
                for(int i=0;i<20;i++){
                    DatagramPacket p=new DatagramPacket(new byte[1500],1500);car.receive(p);
                    DataInputStream in=new DataInputStream(new ByteArrayInputStream(p.getData(),0,p.getLength()));
                    ProtocolCheck.check(p.getLength()==1212&&in.readUnsignedShort()==0x8063);
                    int sequence=in.readUnsignedShort();long now=in.readInt()&0xffffffffL;in.readInt();
                    ProtocolCheck.check(next<0||sequence==next&&(now-time&0xffffffffL)==300);
                    next=sequence+1&0xffff;time=now;
                    ProtocolCheck.check(in.readUnsignedShort()==(i*600&0xffff)&&in.readUnsignedShort()==(i*600+1&0xffff));
                }
                ProtocolCheck.check(soap(port,"GetApplicationStatus","0x00000003").contains("Foreground"));
                ProtocolCheck.check(soap(port,"TerminateApplication","0x00000003").contains("<TerminationResult>1<"));
                ProtocolCheck.check(l.owner!=null);
            }
            // The firmware just closes its port. Then the phone must get its sound back.
            if(!stopped.await(10,TimeUnit.SECONDS)||!closed.await(2,TimeUnit.SECONDS)){
                // Not every system reports a closed port to the sender. Android does.
                if(!System.getProperty("os.name").startsWith("Windows"))throw new IOException("Sound went on after the car stopped");
                System.out.println("SKIPPED: this system does not report a closed UDP port");
            }else{
                // The car asks the same port again when MirrorLink is opened a second time.
                try(DatagramSocket car=new DatagramSocket(0,ip)){
                    car.setSoTimeout(500);
                    for(int i=0;;i++){
                        car.send(new DatagramPacket(new byte[]{1},1,ip,l.sound.port()));
                        try{car.receive(new DatagramPacket(new byte[1500],1500));break;}catch(SocketTimeoutException e){if(i==9)throw new IOException("No sound the second time");}
                    }
                }
                opened[0]--;
            }
            ProtocolCheck.check(opened[0]==1);
        }
        ProtocolCheck.check(stopped.await(3,TimeUnit.SECONDS)&&closed.await(3,TimeUnit.SECONDS));
    }
}
