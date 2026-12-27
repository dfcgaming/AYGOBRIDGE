package local.aygobridge;
import java.net.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

final class Discovery {
    static boolean usb(String name) {
        return name.matches("(usb|ncm|rndis|gsi|ecm)[0-9]+");
    }
    /** Wi-Fi only counts when the user chose it: anyone on that network could reach the link. */
    static boolean carries(String name,boolean wifi) {
        return usb(name)||wifi&&name.matches("wlan[0-9]+");
    }
    /**
     * The address for the car link on an interface, or null. Android's tethering picks a private one,
     * mostly 10.x. A link-local one only counts while there is nothing better.
     */
    static InterfaceAddress address(NetworkInterface n) {
        InterfaceAddress spare=null;
        for(InterfaceAddress a:n.getInterfaceAddresses()){
            InetAddress ip=a.getAddress();
            if(!(ip instanceof Inet4Address)||a.getNetworkPrefixLength()<16)continue;
            if(ip.isSiteLocalAddress())return a;
            if(ip.isLinkLocalAddress())spare=a;
        }
        return spare;
    }
    /**
     * MirrorLink phones should use 192.168.2-127.x on USB (ETSI TS 103 544-1, 5.4.1). The Aygo's
     * firmware does not check it: it takes any address that its DHCP client gets.
     */
    static boolean carRange(InetAddress ip) {
        byte[] b=ip.getAddress();
        return b.length==4&&(b[0]&255)==192&&(b[1]&255)==168&&b[2]>=2;
    }
    static String classify(String message) {
        String[] lines=message.toLowerCase(Locale.ROOT).split("\\r?\\n");
        if(lines.length==0 || !lines[0].equals("m-search * http/1.1"))return "";
        for(String l:lines){
            if(!l.startsWith("st:"))continue;
            String s=l.substring(3).trim();
            if(s.equals("urn:schemas-upnp-org:device:tmserverdevice:1")
                ||s.equals("urn:schemas-upnp-org:service:tmapplicationserver:1")
                ||s.equals("urn:schemas-upnp-org:service:tmclientprofile:1"))return "MirrorLink search received";
            if(s.equals("ssdp:all")||s.equals("upnp:rootdevice"))return "Generic UPnP search only";
        }
        return "";
    }
    static void listen(Consumer<String> report) throws Exception {
        List<NetworkInterface> nets=Collections.list(NetworkInterface.getNetworkInterfaces());
        String found="";
        for(NetworkInterface n:nets) {
            if(!usb(n.getName()))continue;
            found+=n.getName()+" ";
            for(InterfaceAddress ia:n.getInterfaceAddresses()){
                InetAddress local=ia.getAddress();
                if(!(local instanceof Inet4Address)||!n.isUp())continue;
                InetAddress group=InetAddress.getByName("239.255.255.250");
                String prefix=n.getName()+"   "+local.getHostAddress()+"\n";
                try(MulticastSocket sock=new MulticastSocket(null)){
                    sock.setReuseAddress(true);
                    sock.bind(new InetSocketAddress(group,1900));
                    sock.joinGroup(new InetSocketAddress(group,1900),n);
                    sock.setSoTimeout(750);
                    report.accept(prefix+"Listening for USB discovery…");
                    byte[] data=new byte[4096];
                    while(!Thread.currentThread().isInterrupted()){
                        DatagramPacket p=new DatagramPacket(data,data.length);
                        try{sock.receive(p);}catch(SocketTimeoutException e){
                            if(!n.isUp())return;
                            continue;
                        }
                        if(!n.equals(NetworkInterface.getByInetAddress(local)))return;
                        int bits=ia.getNetworkPrefixLength();
                        if(bits<1||bits>32||p.getAddress().equals(local))continue;
                        byte[] a=local.getAddress(),b=p.getAddress().getAddress();
                        boolean same=b.length==4;
                        for(int i=0;same&&i<bits;i++)
                            same=((a[i/8]^b[i/8])&(128>>(i%8)))==0;
                        if(!same)continue;
                        String type=classify(new String(data,0,p.getLength(),StandardCharsets.US_ASCII));
                        if(!type.isEmpty())report.accept(prefix+type);
                        if(type.startsWith("MirrorLink")){Thread.currentThread().interrupt();return;}
                    }
                }
                return;
            }
        }
        report.accept(found.isEmpty()?"No USB network visible to this app":found+" • No active IPv4 address");
    }
}
