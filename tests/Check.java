package local.aygobridge;
public class Check {
 public static void main(String[] args)throws Exception{
  var root=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.ByteArrayInputStream(Link.app.getBytes("UTF-8")));
  for(String name:new String[]{"app","icon","appID","allowedProfileIDs"})ProtocolCheck.check(root.getElementsByTagName(name).getLength()==2);
  // The Aygo launches an app only when its provider matches the vendor the firmware recognises.
  var providers=root.getElementsByTagName("provider");ProtocolCheck.check(providers.getLength()==2);
  for(int i=0;i<providers.getLength();i++)ProtocolCheck.check(providers.item(i).getTextContent().equals("SAMSUNG_ELECTRONICS"));
  var factory=javax.xml.parsers.DocumentBuilderFactory.newInstance();factory.setNamespaceAware(true);
  for(String action:new String[]{"GetApplicationList","GetApplicationStatus"}){
   String wire=new String(ProtocolCheck.soap(action),java.nio.charset.StandardCharsets.UTF_8);String soap=wire.substring(wire.indexOf("<?xml"));var doc=factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(soap.getBytes("UTF-8")));ProtocolCheck.check(doc.getElementsByTagName(action.equals("GetApplicationList")?"AppListing":"AppStatus").getLength()==1);if(action.equals("GetApplicationList")){ProtocolCheck.check(doc.getElementsByTagName("appList").getLength()==1);for(String name:new String[]{"app","icon","appID","allowedProfileIDs"})ProtocolCheck.check(doc.getElementsByTagName(name).getLength()==2);}else ProtocolCheck.check(doc.getElementsByTagName("appStatusList").getLength()==1);
  }
  int[] picture=new int[800*480];for(int i=0;i<picture.length;i++)picture[i]=i+1;
  ProtocolCheck.run(picture);
  System.out.println("PASS: XML, two entries and icons, loopback SOAP, RFB, 384000 synthetic pixels and pointer test");
 }
}


