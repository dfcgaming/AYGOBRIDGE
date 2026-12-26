package local.aygobridge;
public class Check {
 public static void main(String[] args)throws Exception{
  var root=javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.ByteArrayInputStream(Link.app.getBytes("UTF-8")));
  for(String name:new String[]{"app","icon","appID","allowedProfileIDs"})ProtocolCheck.check(root.getElementsByTagName(name).getLength()==2);
  int[] picture=new int[800*480];for(int i=0;i<picture.length;i++)picture[i]=i+1;
  ProtocolCheck.run(picture);
  System.out.println("PASS: XML, two entries and icons, loopback SOAP, RFB, 384000 synthetic pixels and pointer test");
 }
}
