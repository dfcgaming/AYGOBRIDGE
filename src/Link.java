package local.aygobridge;
import java.io.*;
import java.util.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.nio.charset.StandardCharsets;

final class Link implements Closeable {
    static final String DEVICE="urn:schemas-upnp-org:device:TmServerDevice:1", SERVICE="urn:schemas-upnp-org:service:";
    static final String[] types={"TmApplicationServer","TmClientProfile"};
    static final String[][] actions={{"GetApplicationList","AppListingFilter ProfileID","AppListing"},
        {"LaunchApplication","AppID ProfileID","AppURI"},{"TerminateApplication","AppID ProfileID","TerminationResult"},
        {"GetApplicationStatus","AppID","AppStatus"},{"GetMaxNumProfiles","","NumProfilesAllowed"},
        {"SetClientProfile","ProfileID ClientProfile","ResultProfile"},{"GetClientProfile","ProfileID","ClientProfile"}};
    static final String xml="<?xml version=\"1.0\" encoding=\"utf-8\"?>";
    static byte[] icon=new byte[0];
    // The Aygo head unit (AvMain isToyota13DASAMSUNGApplication, code at 0x546860) lists a MirrorLink
    // app only when ALL of these are sent, proven on the real 0810 firmware (listing=1); removing any
    // one drops it to listing=0:
    //   1. device.xml <manufacturer> == "SAMSUNG_ELECTRONICS"      (see device())
    //   2. app <providerName> == "Samsung Electronics"             (this exact tag, not <provider>)
    //   3. remotingInfo protocolID == VNC
    //   4. appInfo appCategory == 0x00010001
    //   5. displayInfo contentCategory with bit 0x00010000 set
    // The icon does not have to be served for listing. AygoBridge is an independent project, not
    // made by or affiliated with Samsung; the app name stays AygoBridge and no signature is forged.
    // Listing is proven on the firmware; end-to-end LaunchApplication delivery is still being verified.
    static final String SAMSUNG="SAMSUNG_ELECTRONICS";   // device.xml <manufacturer>
    static final String PROVIDER="Samsung Electronics";  // app <providerName>, exact capitalisation
    static final String entry="<app><appID>0x00000002</appID><name>AygoBridge</name><providerName>"+PROVIDER+"</providerName><description>Parked dashboard</description><iconList><icon><mimetype>image/png</mimetype><width>128</width><height>128</height><depth>24</depth><url>/icons/static-test-v1.png</url></icon></iconList><allowedProfileIDs>0</allowedProfileIDs><remotingInfo><protocolID>VNC</protocolID></remotingInfo><appInfo><appCategory>0x00010001</appCategory></appInfo><displayInfo><contentCategory>0x00010000</contentCategory><trustLevel>0x0000</trustLevel></displayInfo><resourceStatus>free</resourceStatus></app>";
    // The unit plays the phone's sound only when the list has an app with protocolID RTP, a format
    // list with 99 and appCategory 0xF0000001 (AvMain doEntryActionRTPLaunching, 0x54ca50). It launches
    // that app by itself when AygoBridge opens, and does not list it.
    static final String soundEntry=entry.replace("0x00000002","0x00000003").replace("AygoBridge","AygoBridge Sound").replace("0x00010001","0xF0000001").replace("Parked dashboard","Phone sound")
        .replace("<protocolID>VNC</protocolID>","<protocolID>RTP</protocolID><format>99</format><direction>out</direction>")
        .replaceAll("<displayInfo>.*</displayInfo>","<audioInfo><audioType>all</audioType></audioInfo>");
    static final String app="<appList>"+entry.replace("0x00000002","0x00000001").replace("AygoBridge","AygoBridge Display").replace("0x00010001","0xF0000001")+entry+soundEntry+"</appList>";
    final InetAddress ip;
    final int prefix;
    final Consumer<String> log;
    final String uuid="uuid:"+UUID.randomUUID();
    final Rfb.Panel panel;
    final ExecutorService pool=Executors.newFixedThreadPool(3);
    volatile boolean closed=false;
    volatile Socket client,request;
    volatile InetAddress owner;
    volatile ServerSocket http,rfb;
    volatile MulticastSocket udp;
    volatile int size=128;volatile boolean live=false;
    volatile Runnable onEnd=()->{};
    /** Set before start(). Without it the car gets no sound. */
    volatile Sound.Source speaker;
    volatile Sound sound;
    Link(InetAddress addr,int bits,Consumer<String> logger,Rfb.Panel view){
        ip=addr;prefix=bits;log=logger;panel=view;
    }
    boolean allowed(InetAddress peer){
        byte[] a=ip.getAddress(),b=peer.getAddress();
        if(b.length!=4||prefix<8||prefix>32||peer.isMulticastAddress()||peer.isAnyLocalAddress())return false;
        for(int i=0;i<prefix;i++)if(((a[i/8]^b[i/8])&(128>>(i%8)))!=0)return false;
        return owner==null||owner.equals(peer);
    }
    int start(NetworkInterface net,boolean advertise)throws IOException {
        http=new ServerSocket(0,4,ip);rfb=new ServerSocket(0,1,ip);
        if(speaker!=null)sound=new Sound(this,speaker);
        if(advertise){
            udp=new MulticastSocket(null);udp.setReuseAddress(true);udp.setTimeToLive(1);
            udp.setNetworkInterface(net);
            InetAddress group=InetAddress.getByName("239.255.255.250");
            udp.bind(new InetSocketAddress(group,1900));udp.joinGroup(new InetSocketAddress(group,1900),net);
            pool.execute(()->discovery(group));
        }
        pool.execute(()->{
            while(!closed)try(Socket s=http.accept()){
                request=s;
                if(!closed&&allowed(s.getInetAddress()))handle(s);
            }catch(IOException e){if(!closed)log.accept("HTTP: "+e.getMessage());}
        });
        pool.execute(()->{
            while(!closed)try(Socket s=rfb.accept()){
                client=s;
                if(closed||owner==null||!allowed(s.getInetAddress()))continue;
                s.setSoTimeout(30000);s.setTcpNoDelay(true);live=true;
                log.accept("Display client connected");
                Rfb.session(s.getInputStream(),s.getOutputStream(),panel,log);
            }catch(IOException e){if(!closed)log.accept("Display: "+e.getMessage());}
            finally{if(live){live=false;onEnd.run();}}
        });
        return http.getLocalPort();
    }
    String ids(){return "0x00000001,0x00000002"+(sound==null?"":",0x00000003");}
    static boolean forSound(String request){return request.matches("(?is).*<AppID>\\s*(0x)?0*3\\s*</AppID>.*");}
    String location(){return "http://"+ip.getHostAddress()+":"+http.getLocalPort();}
    void discovery(InetAddress group){
        String[] targets={"upnp:rootdevice",uuid,DEVICE,SERVICE+types[0]+":1",SERVICE+types[1]+":1"};
        long due=0;int count=0;
        try(MulticastSocket sender=new MulticastSocket(new InetSocketAddress(ip,0))){
            sender.setNetworkInterface(NetworkInterface.getByInetAddress(ip));sender.setTimeToLive(1);
            udp.setSoTimeout(800);
            while(!closed){
                boolean notify=System.nanoTime()>=due;
                String find="ssdp:all";
                InetSocketAddress to=new InetSocketAddress(group,1900);
                if(!notify){
                    DatagramPacket p=new DatagramPacket(new byte[4096],4096);
                    try{udp.receive(p);}catch(SocketTimeoutException e){continue;}
                    if(!allowed(p.getAddress())||ip.equals(p.getAddress()))continue;
                    String msg=new String(p.getData(),0,p.getLength(),StandardCharsets.US_ASCII);
                    if(Discovery.classify(msg).isEmpty()){log.accept("Other SSDP traffic");continue;}
                    find=header(msg,"ST");to=new InetSocketAddress(p.getAddress(),p.getPort());
                    log.accept(Discovery.classify(msg));
                }else{due=System.nanoTime()+(count++<3?2L:6L)*1000000000L;}
                for(String t:targets){
                    if(!find.equalsIgnoreCase("ssdp:all")&&!t.equalsIgnoreCase(find))continue;
                    String body=(notify?"NOTIFY * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nNTS: ssdp:alive\r\nNT: ":"HTTP/1.1 200 OK\r\nEXT:\r\nST: ")+t+
                    "\r\nUSN: "+uuid+(t.equals(uuid)?"":"::"+t)+"\r\nCACHE-CONTROL: max-age=60\r\nLOCATION: "+location()+"/device.xml\r\nSERVER: Android/15 UPnP/1.0 AygoBridge/0.3\r\n\r\n";
                    byte[] data=body.getBytes(StandardCharsets.US_ASCII);
                    sender.send(new DatagramPacket(data,data.length,to));
                }
                if(!notify)Thread.sleep(150);
            }
        }catch(Exception e){if(!closed)log.accept("Discovery: "+e.getMessage());}
    }
    static String header(String s,String key){
        for(String line:s.split("\r\n"))if(line.regionMatches(true,0,key+":",0,key.length()+1))return line.substring(key.length()+1).trim();
        return "";
    }
    static String tag(String name,String val){return "<"+name+">"+val+"</"+name+">";}
    static String escape(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");}
    String device(){
        String services="";
        for(String t:types)services+=tag("service",tag("serviceType",SERVICE+t+":1")+tag("serviceId","urn:upnp-org:serviceId:"+t+"1")+tag("SCPDURL","/"+t+".xml")+tag("controlURL","/"+t)+tag("eventSubURL","/"+t+"/event"));
        return xml+"<root xmlns=\"urn:schemas-upnp-org:device-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>"+
            tag("device",tag("deviceType",DEVICE)+tag("friendlyName","AygoBridge")+tag("manufacturer",SAMSUNG)+tag("modelName","USB prototype")+tag("UDN",uuid)+tag("serviceList",services))+"</root>";
    }
    static String scpd(int service){
        String list="",vars="";Set<String> seen=new HashSet<>();
        for(int k=0;k<actions.length;k++){
            if((k<4?0:1)!=service)continue;
            String[] a=actions[k];String args="";
            for(int j=1;j<=2;j++)for(String name:a[j].split(" ")){
                if(name.isEmpty())continue;
                args+=tag("argument",tag("name",name)+tag("direction",j==1?"in":"out")+tag("relatedStateVariable","A_ARG_TYPE_"+name));
                if(seen.add(name))vars+="<stateVariable sendEvents=\"no\">"+tag("name","A_ARG_TYPE_"+name)+tag("dataType",name.equals("ProfileID")||name.startsWith("Num")?"ui4":name.equals("TerminationResult")?"boolean":name.equals("AppURI")?"uri":"string")+"</stateVariable>";
            }
            list+=tag("action",tag("name",a[0])+tag("argumentList",args));
        }
        if(service==0)for(String e:new String[]{"AppListUpdate","AppStatusUpdate"})vars+="<stateVariable sendEvents=\"yes\">"+tag("name",e)+tag("dataType","string")+"</stateVariable>";
        return xml+"<scpd xmlns=\"urn:schemas-upnp-org:service-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>"+tag("actionList",list)+tag("serviceStateTable",vars)+"</scpd>";
    }
    void handle(Socket s)throws IOException {
        s.setSoTimeout(4000);
        InputStream in=new BufferedInputStream(s.getInputStream());
        StringBuilder head=new StringBuilder();
        while(head.length()<8192){
            int c=in.read();if(c<0)return;head.append((char)c);
            int l=head.length();if(l>=4&&head.substring(l-4).equals("\r\n\r\n"))break;
        }
        String headers=head.toString(),first=headers.split("\r\n")[0];
        log.accept("USB HTTP "+first.split(" ")[0].replaceAll("[^A-Z]","")+" "+(first.contains("TmClientProfile")?"profile":first.contains("TmApplicationServer")?"application":"other"));String payload="";String body=null;String len=header(headers,"Content-Length");
        if(!len.isEmpty()){
            if(!len.matches("[0-9]{1,5}"))return;
            byte[] raw=new byte[Integer.parseInt(len)];new DataInputStream(in).readFully(raw);payload=new String(raw,StandardCharsets.UTF_8);if(payload.contains("AppListingFilter"))log.accept("Filter "+payload.replaceAll("(?s).*?<AppListingFilter>","").split("<")[0].substring(0,Math.min(120,payload.replaceAll("(?s).*?<AppListingFilter>","").split("<")[0].length())));
        }
        if(first.startsWith("SUBSCRIBE /")){
            String sid="uuid:"+UUID.randomUUID();
            String cb=header(headers,"CALLBACK");
            String re="^<http://"+java.util.regex.Pattern.quote(s.getInetAddress().getHostAddress())+":([0-9]{2,5})(/[A-Za-z0-9_./%-]*)>$";
            java.util.regex.Matcher m=java.util.regex.Pattern.compile(re).matcher(cb);
            if(m.matches() && Integer.parseInt(m.group(1))<=65535 && Integer.parseInt(m.group(1))>=1024){
                OutputStream o=s.getOutputStream();o.write(("HTTP/1.1 200 OK\r\nSID: "+sid+"\r\nTIMEOUT: Second-300\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));o.flush();
                String path=m.group(2);int port=Integer.parseInt(m.group(1));InetAddress peer=s.getInetAddress();
                new Thread(()->{
                    try(Socket notify=new Socket()){
                        Thread.sleep(250);if(closed)return;
                        notify.bind(new InetSocketAddress(ip,0));notify.connect(new InetSocketAddress(peer,port),1800);
                        String data=xml+"<e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\"><e:property><AppListUpdate>"+ids()+"</AppListUpdate></e:property><e:property><AppStatusUpdate>"+ids()+"</AppStatusUpdate></e:property></e:propertyset>";
                        if(first.contains("TmClientProfile"))data=xml+"<e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\"><e:property><UnusedProfileIDs></UnusedProfileIDs></e:property></e:propertyset>";
                        String event="NOTIFY "+path+" HTTP/1.1\r\nHOST: "+peer.getHostAddress()+":"+port+"\r\nCONTENT-TYPE: text/xml; charset=\"utf-8\"\r\nNT: upnp:event\r\nNTS: upnp:propchange\r\nSID: "+sid+"\r\nSEQ: 0\r\nContent-Length: "+data.length()+"\r\nConnection: close\r\n\r\n"+data;
                        notify.getOutputStream().write(event.getBytes(StandardCharsets.UTF_8));log.accept("App event sent");
                    }catch(Exception e){log.accept("Event failed "+e.getClass().getSimpleName());}
                }).start();return;
            }
        }
        if(first.startsWith("GET /icon.png ")||first.startsWith("GET /icons/static-test-v1.png ")){
            byte[] img=icon;if(size!=128){android.graphics.Bitmap src=android.graphics.BitmapFactory.decodeByteArray(icon,0,icon.length);ByteArrayOutputStream buf=new ByteArrayOutputStream();android.graphics.Bitmap.createScaledBitmap(src,size,size,true).compress(android.graphics.Bitmap.CompressFormat.PNG,100,buf);img=buf.toByteArray();} OutputStream os=s.getOutputStream();
            os.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: "+img.length+"\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            os.write(img);os.flush();log.accept("Dashboard icon requested 128x128");return;
        }
        if(first.startsWith("GET /device.xml ")){body=device();log.accept("Device description requested");}
        for(int i=0;i<2;i++){
            String t=types[i];
            if(first.startsWith("GET /"+t+".xml "))body=scpd(i);
            if(!first.startsWith("POST /"+t+" "))continue;
            String action=header(headers,"SOAPAction").replace("\"","");
            for(int k=0;k<actions.length;k++){
                String[] a=actions[k];
                if((k<4?0:1)!=i||!action.equals(SERVICE+t+":1#"+a[0]))continue;
                String value="<clientProfile><clientID>1</clientID></clientProfile>";
                switch(k){
                    case 0:log.accept("Profile "+(payload.contains("<ProfileID>0</ProfileID>")?"zero":"other"));value=(sound==null?app.replace(soundEntry,""):app).replace(">80<",">"+size+"<");break;
                    case 1:owner=s.getInetAddress();value=sound!=null&&forSound(payload)?"RTP://"+ip.getHostAddress()+":"+sound.port():"VNC://"+ip.getHostAddress()+":"+rfb.getLocalPort();break;
                    case 2:value="1";if(sound!=null&&forSound(payload))break;if(client!=null)client.close();owner=null;break;
                    case 3:
                      String entries="";
                      java.util.regex.Matcher ids=java.util.regex.Pattern.compile("<AppID>([0-9a-fA-FxX*]{1,12})</AppID>").matcher(payload);
                      String asked=ids.find()?ids.group(1):"*";log.accept("Status requested "+asked);
                      for(int id=1;id<=(sound==null?2:3);id++){
                        if(!asked.equals("*")&&!asked.matches("(?i)(0x)?0*"+id))continue;
                        String state=(id==3?sound.playing:live)?"Foreground":"Notrunning";
                        entries+=tag("appStatus",tag("appID","0x"+id)+tag("status",tag("profileID","0")+tag("statusType",state)));
                      }
                      value="<appStatusList xmlns=\"urn:schemas-upnp-org:tmapplicationserver:appstatus-1-0\">"+entries+"</appStatusList>";break;
                    case 5:
                      java.util.regex.Matcher dim=java.util.regex.Pattern.compile("<width>([0-9]{1,3})</width>").matcher(payload.replace("&lt;","<").replace("&gt;",">"));if(dim.find()){int w=Integer.parseInt(dim.group(1));if(w>=16&&w<=512){size=w;log.accept("Icon width "+w);}} int begin=payload.indexOf("<ClientProfile>"),stop=payload.indexOf("</ClientProfile>");
                      if(begin>=0&&stop>begin+15&&stop-begin<8192){
                        String p=payload.substring(begin+15,stop);
                        java.util.regex.Matcher preference=java.util.regex.Pattern.compile("<(width|height|depth|mimetype)>([a-zA-Z0-9/+.-]{1,24})<").matcher(p.replace("&lt;","<").replace("&gt;",">"));while(preference.find())log.accept(preference.group(1)+" "+preference.group(2));log.accept("Profile tags "+p.replace("&lt;","<").replace("&gt;",">").replaceAll(">[^<]*",">").replaceAll("<[^>]*? ","<").replaceAll("</[^>]*>","").replaceAll("[^A-Za-z<>]",""));if(p.startsWith("&lt;"))value=p.replace("&lt;","<").replace("&gt;",">").replace("&quot;","\"").replace("&amp;","&");
                      }
                      break;
                    case 4:value="1";break;
                }
                log.accept(a[0]);
                String arg=tag(a[2],value.startsWith("<")?value:escape(value));body=xml+"<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:"+a[0]+"Response xmlns:u=\""+SERVICE+t+":1\">"+arg+"</u:"+a[0]+"Response></s:Body></s:Envelope>";
            }
        }
        byte[] data=(body==null?"":body).getBytes(StandardCharsets.UTF_8);
        OutputStream out=s.getOutputStream();
        out.write(("HTTP/1.1 "+(body==null?"404 Not Found":"200 OK")+"\r\nContent-Type: text/xml; charset=\"utf-8\"\r\nContent-Length: "+data.length+"\r\nConnection: close\r\nEXT:\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(data);out.flush();
    }
    public void close(){
        closed=true;
        for(Closeable c:new Closeable[]{udp,http,rfb,request,client,sound})if(c!=null)try{c.close();}catch(IOException ignored){}
        pool.shutdownNow();
    }
}


