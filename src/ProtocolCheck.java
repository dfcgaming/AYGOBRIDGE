package local.aygobridge;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
final class ProtocolCheck {
    static void check(boolean ok)throws IOException{if(!ok)throw new IOException("Unexpected protocol reply");}
    static byte[] soap(String action)throws Exception{
        InetAddress ip=InetAddress.getByName("127.0.0.1");try(Link l=new Link(ip,32,t->{},new Rfb.Panel(){public int[] pixels(){return new int[Rfb.W*Rfb.H];}public void press(int x,int y){}})){int port=l.start(null,false);try(Socket s=new Socket(ip,port)){s.setSoTimeout(2500);String req="POST /TmApplicationServer HTTP/1.1\r\nHost: 127.0.0.1\r\nSOAPAction: \""+Link.SERVICE+Link.types[0]+":1#"+action+"\"\r\nContent-Length: 0\r\n\r\n";s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));ByteArrayOutputStream data=new ByteArrayOutputStream();byte[] buf=new byte[2048];int n;while((n=s.getInputStream().read(buf))!=-1)data.write(buf,0,n);return data.toByteArray();}}
    }
    static void run()throws Exception{run(new int[Rfb.W*Rfb.H]);}
    static void run(int[] picture)throws Exception{
        InetAddress ip=InetAddress.getByName("127.0.0.1");
        int[] tap={0};
        try(Link l=new Link(ip,32,t->{},new Rfb.Panel(){
            public int[] pixels(){return picture;}
            public void press(int x,int y){tap[0]=x+y;}
        })){
            int port=l.start(null,false);
            for(String action:new String[]{"GetApplicationList","LaunchApplication"}){
                try(Socket s=new Socket(ip,port)){
                    s.setSoTimeout(2500);
                    String req="POST /TmApplicationServer HTTP/1.1\r\nHost: 127.0.0.1\r\nSOAPAction: \""+Link.SERVICE+Link.types[0]+":1#"+action+"\"\r\nContent-Length: 0\r\n\r\n";
                    s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
                    BufferedReader r=new BufferedReader(new InputStreamReader(s.getInputStream()));
                    String line;boolean match=false;
                    while((line=r.readLine())!=null)if(line.contains(action.startsWith("Get")?"AygoBridge":"VNC://127.0.0.1:"))match=true;
                    check(match);
                }
            }
            try(Socket s=new Socket(ip,l.rfb.getLocalPort())){
                s.setSoTimeout(3000);
                DataInputStream in=new DataInputStream(s.getInputStream());
                DataOutputStream out=new DataOutputStream(s.getOutputStream());
                byte[] ver=new byte[12];in.readFully(ver);out.write(ver);
                check(in.readUnsignedShort()==257);out.writeByte(1);check(in.readInt()==0);out.writeByte(1);
                check(in.readShort()==Rfb.W&&in.readShort()==Rfb.H);in.readFully(new byte[30]);
                out.writeInt(0x02000002);out.writeInt(-523);out.writeInt(-524);
                check(in.readInt()==0x8001000c);in.readFully(new byte[12]);
                check(in.readInt()==0x8003001c);in.readFully(new byte[28]);
                Rfb.send(out,12,2<<16);
                check(in.readInt()==0x800b0004&&in.readInt()==0x14020000);
                out.write(new byte[]{5,1,0,45,0,67,3,0,0,0,0,0,0,1,0,1});
                check(in.readInt()==2);in.readFully(new byte[8]);
                check(in.readInt()==-524&&in.readInt()==2);in.readFully(new byte[32]);
                out.write(new byte[]{3,0,0,0,0,0,(byte)(Rfb.W>>8),(byte)Rfb.W,(byte)(Rfb.H>>8),(byte)Rfb.H});
                check(in.readInt()==2);in.readFully(new byte[44]);int distinct=0;
                for(int pixel:picture){int rgb=Integer.reverseBytes(in.readInt());check((pixel&0xffffff)==rgb);if(rgb!=(picture[0]&0xffffff))distinct++;}
                if(picture[0]!=0)check(distinct>1000);
                check(tap[0]==112);
                Rfb.send(out,12,3<<16);
                check(in.readInt()==0x800b0004&&in.readInt()==0x14030000);
                // The screen stays up in restricted driving mode, so the link must keep answering.
                Rfb.send(out,12,2<<16);
                check(in.readInt()==0x800b0004&&in.readInt()==0x14020000);
            }
        }
    }
}
