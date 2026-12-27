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
  var providerNames=root.getElementsByTagName("providerName");ProtocolCheck.check(providerNames.getLength()==2);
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
  int[] picture=new int[800*480];for(int i=0;i<picture.length;i++)picture[i]=i+1;
  ProtocolCheck.run(picture);
  System.out.println("PASS: XML, two entries and icons, loopback SOAP, RFB, 384000 synthetic pixels pointer and RTP sound test");
 }
}


