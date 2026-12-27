package local.aygobridge;
public class Check {
 public static void main(String[] args)throws Exception{
  var root=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.ByteArrayInputStream(Link.app.getBytes("UTF-8")));
  for(String name:new String[]{"app","icon","appID","allowedProfileIDs"})ProtocolCheck.check(root.getElementsByTagName(name).getLength()==3);
  // The real firmware plays sound only from an entry with these three values.
  ProtocolCheck.check(Link.soundEntry.contains("<appID>0x00000003</appID>")&&Link.soundEntry.contains("<protocolID>RTP</protocolID><format>99</format>")&&Link.soundEntry.contains("<appCategory>0xF0000001</appCategory>")&&!Link.soundEntry.contains("displayInfo"));
  // The Aygo lists an app only with the full Samsung field set, proven on the real 0810 firmware:
  // <providerName>Samsung Electronics, contentCategory bit 0x00010000, device manufacturer
  // SAMSUNG_ELECTRONICS (plus appCategory 0x00010001 and VNC, checked elsewhere).
  var providerNames=root.getElementsByTagName("providerName");ProtocolCheck.check(providerNames.getLength()==3);
  for(int i=0;i<providerNames.getLength();i++)ProtocolCheck.check(providerNames.item(i).getTextContent().equals("Samsung Electronics"));
  var contentCats=root.getElementsByTagName("contentCategory");ProtocolCheck.check(contentCats.getLength()==2);
  for(int i=0;i<contentCats.getLength();i++)ProtocolCheck.check(contentCats.item(i).getTextContent().equals("0x00010000"));
  Link probe=new Link(java.net.InetAddress.getByName("192.168.7.2"),24,m->{},null);
  var dev=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.ByteArrayInputStream(probe.device().getBytes("UTF-8")));
  ProtocolCheck.check(dev.getElementsByTagName("manufacturer").item(0).getTextContent().equals("SAMSUNG_ELECTRONICS"));
  var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
  for(String action:new String[]{"GetApplicationList","GetApplicationStatus"}){
   String wire=new String(ProtocolCheck.soap(action),java.nio.charset.StandardCharsets.UTF_8);String soap=wire.substring(wire.indexOf("<?xml"));var doc=factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(soap.getBytes("UTF-8")));ProtocolCheck.check(doc.getElementsByTagName(action.equals("GetApplicationList")?"AppListing":"AppStatus").getLength()==1);if(action.equals("GetApplicationList")){ProtocolCheck.check(doc.getElementsByTagName("appList").getLength()==1);for(String name:new String[]{"app","icon","appID","allowedProfileIDs"})ProtocolCheck.check(doc.getElementsByTagName(name).getLength()==2);}else ProtocolCheck.check(doc.getElementsByTagName("appStatusList").getLength()==1);
  }
  SoundCheck.run();
  AdbCheck.run();
  int[] picture=new int[Rfb.W*Rfb.H];for(int i=0;i<picture.length;i++)picture[i]=i+1;
  ProtocolCheck.run(picture);
  picture();
  System.out.println("PASS: XML, two entries and icons, loopback SOAP, RFB, whole-screen synthetic pixels, pointer and RTP sound test");
 }
 /** A 16-bit head unit like the Aygo's: run-length encoding, and only the changes after the first picture. */
 static void picture()throws Exception{
  int[][] shown={new int[Rfb.W*Rfb.H]};
  var noise=new java.util.Random(1);
  for(int i=0;i<Rfb.W*Rfb.H;i++)shown[0][i]=i/Rfb.W<240?0x102030:noise.nextInt(1<<24);
  try(var server=new java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"));
      var car=new java.net.Socket(server.getInetAddress(),server.getLocalPort());var phone=server.accept()){
   car.setSoTimeout(5000);
   Thread t=new Thread(()->{try{Rfb.session(phone.getInputStream(),phone.getOutputStream(),new Rfb.Panel(){
     public int[] pixels(){synchronized(shown){return shown[0];}}
     public void press(int x,int y){}
    },m->{});}catch(java.io.IOException closed){}});
   t.setDaemon(true);t.start();
   var in=new java.io.DataInputStream(new java.io.BufferedInputStream(car.getInputStream()));
   var out=new java.io.DataOutputStream(car.getOutputStream());
   byte[] version=new byte[12];in.readFully(version);out.write(version);
   in.readFully(new byte[2]);out.writeByte(1);in.readInt();out.writeByte(1);in.readFully(new byte[34]);
   out.writeInt(0x02000004);for(int e:new int[]{0,-223,-524,-523})out.writeInt(e);
   in.readFully(new byte[48]);
   out.write(new byte[]{0,0,0,0,16,16,0,1,0,31,0,63,0,31,11,5,0,0,0,0});
   int[] screen=new int[Rfb.W*Rfb.H];
   ask(out,false);
   ProtocolCheck.check(update(in,screen)==Rfb.W*Rfb.H);same(screen,shown[0]);
   // Two small changes, and one that is not visible in 16-bit colour.
   int[] next=shown[0].clone();next[10*Rfb.W+20]=0xff0000;next[30*Rfb.W+50]=0xff0000;next[200*Rfb.W+5]^=1;
   ask(out,true);
   Thread.sleep(100);ProtocolCheck.check(in.available()==0); // Nothing changed yet, so no answer yet.
   synchronized(shown){shown[0]=next;}
   ProtocolCheck.check(update(in,screen)==31*21);same(screen,next);
   // A request made before the picture is read still counts.
   int[] last=next.clone();for(int y=0;y<Rfb.H;y++)for(int x=100;x<700;x++)last[y*Rfb.W+x]=0x00ff00;
   ask(out,true);synchronized(shown){shown[0]=last;}
   ProtocolCheck.check(update(in,screen)==600*Rfb.H);same(screen,last);
  }
 }
 static void ask(java.io.DataOutputStream out,boolean incremental)throws Exception{out.write(new byte[]{3,(byte)(incremental?1:0),0,0,0,0,(byte)(Rfb.W>>8),(byte)Rfb.W,(byte)(Rfb.H>>8),(byte)Rfb.H});}
 static void same(int[] screen,int[] want)throws Exception{for(int i=0;i<want.length;i++)ProtocolCheck.check(screen[i]==(want[i]>>8&0xf800|want[i]>>5&0x7e0|want[i]>>3&31));}
 /** Reads one update the way the 0810 firmware does. Returns the number of pixels in it. */
 static int update(java.io.DataInputStream in,int[] screen)throws Exception{
  ProtocolCheck.check(in.readUnsignedShort()==0);int seen=0;
  for(int n=in.readUnsignedShort();n>0;n--){
   int x=in.readUnsignedShort(),y=in.readUnsignedShort(),w=in.readUnsignedShort(),h=in.readUnsignedShort(),e=in.readInt();
   if(e==-524){in.readFully(new byte[20]);continue;}
   ProtocolCheck.check((e==0||e==-525)&&x+w<=Rfb.W&&y+h<=Rfb.H);seen+=w*h;
   for(int r=y;r<y+h;r++){
    int to=r*Rfb.W+x,end=to+w;
    if(e==0)while(to<end)screen[to++]=in.readUnsignedByte()|in.readUnsignedByte()<<8;
    else for(int runs=in.readUnsignedShort();runs>0;runs--){
     int c=in.readUnsignedByte()|in.readUnsignedByte()<<8;
     for(int length=in.readUnsignedByte();length>=0;length--)screen[to++]=c;
    }
    ProtocolCheck.check(to==end);
   }
  }
  return seen;
 }
}
