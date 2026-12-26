package local.aygobridge;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.media.AudioManager;
import android.media.projection.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.net.*;

public class UsbCheck extends Activity implements Rfb.Panel {
    final Handler ui=new Handler(Looper.getMainLooper());
    volatile Link link;
    volatile boolean running,foreground;
    volatile int[] home;
    TextView status,history;Button start,share;
    String last="",events="",castEvent="";
    int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    TextView line(LinearLayout l,String text,int size,int color){
        TextView t=new TextView(this);t.setText(text);t.setTextSize(size);t.setTextColor(color);
        t.setPadding(0,dp(6),0,dp(6));l.addView(t,-1,-2);return t;
    }
    Button button(LinearLayout l,String name,View.OnClickListener f){
        Button b=new Button(this);b.setText(name);b.setAllCaps(false);b.setOnClickListener(f);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff21455b));
        l.addView(b,-1,dp(55));return b;
    }
    Bitmap draw(){
        Bitmap bmp=Bitmap.createBitmap(800,480,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(bmp);c.drawColor(0xff09131f);
        Paint p=new Paint(1);p.setTextSize(28);p.setColor(0xff75e3cc);
        c.drawText("AygoBridge",24,47,p);
        p.setTextAlign(Paint.Align.RIGHT);p.setTextSize(20);c.drawText("USB   /   Parked test",776,44,p);
        String[] names={"Google Maps","Flitsmeister","Spotify","Previous","Play / pause","Next"};
        int[] colors={0xff203d42,0xff1d385c,0xff183c32,0xff1a2a3b,0xff75e3cc,0xff1a2a3b};
        String[] pkgs={"com.google.android.apps.maps","nl.flitsmeister","com.spotify.music"};
        p.setTextAlign(Paint.Align.CENTER);
        for(int i=0;i<6;i++){
            int x=20+(i%3)*256,mid=x+124;
            p.setColor(colors[i]);c.drawRoundRect(x,i<3?74:348,x+248,i<3?334:456,22,22,p);
            if(i<3)try{
                android.graphics.drawable.Drawable icon=getPackageManager().getApplicationIcon(pkgs[i]);
                icon.setBounds(mid-52,121,mid+52,225);icon.draw(c);
            }catch(Exception ignored){}
            p.setColor(i==4?0xff082129:Color.WHITE);p.setTextSize(i<3?26:23);
            c.drawText(names[i],mid,i<3?283:409,p);
        }
        home=new int[800*480];bmp.getPixels(home,0,800,0,0,800,480);return bmp;
    }
    android.hardware.display.VirtualDisplay vd;
    android.media.ImageReader reader;
    Presentation presentation;
    void openDisplay(){
      try{
        reader=android.media.ImageReader.newInstance(800,480,PixelFormat.RGBA_8888,3);
        reader.setOnImageAvailableListener(r->{
          try(android.media.Image image=r.acquireLatestImage()){
            if(image==null)return;
            android.media.Image.Plane plane=image.getPlanes()[0];
            java.nio.ByteBuffer buf=plane.getBuffer();
            int[] frame=new int[800*480];
            for(int y=0;y<480;y++)for(int x=0;x<800;x++){
              int p=y*plane.getRowStride()+x*plane.getPixelStride();
              frame[y*800+x]=((buf.get(p)&255)<<16)|((buf.get(p+1)&255)<<8)|(buf.get(p+2)&255);
            }
            home=frame;
            if(!first){first=true;log("Virtual frame ready 800x480");new Thread(()->{try{ProtocolCheck.run(frame);log("Local video test passed");try(java.io.FileOutputStream file=new java.io.FileOutputStream(new java.io.File(getExternalFilesDir(null),"dashboard.png"))){int[] colors=frame.clone();for(int i=0;i<colors.length;i++)colors[i]|=0xff000000;Bitmap.createBitmap(colors,800,480,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG,100,file);}}catch(Exception ex){log("Local video error "+ex);}}).start();}
          }catch(Exception e){log("Frame error "+e);}
        },ui);
        vd=getSystemService(android.hardware.display.DisplayManager.class).createVirtualDisplay("AygoBridge USB",800,480,160,reader.getSurface(),android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION|android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
        presentation=new Presentation(this,vd.getDisplay());
        ImageView surface=new ImageView(presentation.getContext());surface.setScaleType(ImageView.ScaleType.FIT_XY);
        surface.setImageBitmap(draw());
        presentation.setContentView(surface);
        presentation.getWindow().setDecorFitsSystemWindows(false);
        presentation.show();
        log("Virtual display "+vd.getDisplay().getDisplayId());
      }catch(Exception e){log("Using dashboard bitmap: "+e);}
    }
    boolean first;
    public int[] pixels(){int[] f=Cast.frame;return Cast.sharing&&f!=null?f:home;}
    public void press(int x,int y){
        if(!foreground||Cast.sharing||x<20||x>=780||(x-20)%256>=248)return;
        int col=(x-20)/256;
        ui.post(()->{
            if(!foreground||Cast.sharing)return;
            if(y>=74&&y<334){
                String pkg=new String[]{"com.google.android.apps.maps","nl.flitsmeister","com.spotify.music"}[col];
                try{
                    Intent i=getPackageManager().getLaunchIntentForPackage(pkg);
                    if(i==null)throw new ActivityNotFoundException();
                    startActivity(i);
                }catch(RuntimeException e){log("Cannot open "+pkg);}
            }else if(y>=348&&y<456){
                int code=new int[]{88,85,87}[col];
                for(int action:new int[]{0,1})getSystemService(AudioManager.class).dispatchMediaKeyEvent(new KeyEvent(action,code));
            }
        });
    }
    public void onCreate(Bundle b){
        super.onCreate(b);
        ScrollView sc=new ScrollView(this);sc.setBackgroundColor(0xff09131f);
        LinearLayout l=new LinearLayout(this);l.setOrientation(1);sc.addView(l);setContentView(sc);
        sc.setOnApplyWindowInsetsListener((v,w)->{
            Insets i=w.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(i.left+dp(20),i.top+dp(10),i.right+dp(20),i.bottom+dp(16));return w;
        });
        line(l,"AygoBridge   /   USB",25,0xff75e3cc);
        line(l,"Parked test only. Connect a data cable to the car and select MirrorLink. Use a trusted USB connection.",15,0xffc7d7e7);
        status=line(l,"Checking USB?",17,Color.WHITE);
        start=button(l,"Start USB link",v->{if(running)stopLink();else begin();});
        share=button(l,"Share one app",v->{
            if(Cast.sharing){stopService(new Intent(this,Cast.class));return;}
            if(link==null||!link.live)return;
            new AlertDialog.Builder(this).setTitle("Share with "+link.owner.getHostAddress()+"?")
            .setMessage("Only continue if the car shows your dashboard. The USB stream is unencrypted. Choose one app in Android?s sharing dialog. Use the phone to operate that app.")
            .setPositiveButton("Choose app",(d,w)->startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),8))
            .setNegativeButton("Cancel",null).show();
        });
        share.setEnabled(false);
        history=line(l,"Session log",14,0xff99ddd5);
        history.setTextIsSelectable(true);
        button(l,"Copy status",v->getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("AygoBridge",status.getText()+"\n"+events)));
        line(l,"Dashboard preview",19,Color.WHITE);
        ImageView preview=new ImageView(this);preview.setImageBitmap(draw());preview.setAdjustViewBounds(true);
        l.addView(preview,-1,-2);
        line(l,"Dashboard buttons open apps on the phone while this page is visible. Sharing is view-only. Audio stays on the phone or Bluetooth.",15,0xffb3c5d5);
        button(l,"Back to launcher",v->finish());
        Bitmap badge=Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888);Canvas cv=new Canvas(badge);cv.drawColor(0xff183c32);Paint pen=new Paint(1);pen.setTextSize(48);pen.setColor(0xff75e3cc);cv.drawText("A",43,87,pen);java.io.ByteArrayOutputStream data=new java.io.ByteArrayOutputStream();badge.compress(Bitmap.CompressFormat.PNG,100,data);Link.icon=data.toByteArray();ui.post(tick);openDisplay();begin();
    }
    void log(String s){ui.post(()->{
        if(isDestroyed()||s.equals(last))return;
        android.util.Log.i("AygoCheck",s);
        last=s;events=android.text.format.DateFormat.format("HH:mm:ss",new Date())+"  "+s+"\n"+events;
        if(events.length()>1250)events=events.substring(0,1250);
        history.setText(events);
    });}
    final Runnable tick=new Runnable(){public void run(){
        if(isDestroyed())return;
        Intent u=registerReceiver(null,new IntentFilter("android.hardware.usb.action.USB_STATE"));
        String cable=u==null?"USB state unavailable":!u.getBooleanExtra("connected",false)?"No USB data connection reported":u.getBooleanExtra("configured",false)?"USB configured":"USB connected, awaiting configuration";
        String ncm=u==null||!u.hasExtra("ncm")?"not reported":u.getBooleanExtra("ncm",false)?"active":"inactive";
        Link l=link;
        status.setText(cable+"\nNCM flag: "+ncm+"\n"+(l==null?(running?"Waiting for USB networking":"Link stopped"):l.ip.getHostAddress()+"  ?  "+(l.live?"Display connected":"Listening")));
        share.setEnabled(l!=null&&l.live);share.setText(Cast.sharing?"Stop sharing":"Share one app");
        if(!castEvent.equals(Cast.event)){castEvent=Cast.event;log(castEvent);}
        ui.postDelayed(this,1200);
    }};
    Thread worker;
    void startIfNeeded(){if(!running)begin();}
    void begin(){
        running=true;start.setText("Stop USB link");getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        worker=new Thread(()->{
            Link current=null;
            try{
                long until=SystemClock.elapsedRealtime()+320000;
                while(running&&!Thread.currentThread().isInterrupted()){
                    if(current!=null){
                        NetworkInterface n=NetworkInterface.getByInetAddress(current.ip);
                        if(n==null||!n.isUp()||!Discovery.usb(n.getName())){log("USB network lost, reconnecting");current.close();current=null;link=null;Cast.active=null;stopService(new Intent(this,Cast.class));Thread.sleep(750);continue;}
                        if(current.live)until=SystemClock.elapsedRealtime()+320000;
                    }else{
                        String msg="Waiting for Android to provide a USB network. Charging and file transfer alone cannot carry MirrorLink.";
                        outer:for(NetworkInterface n:Collections.list(NetworkInterface.getNetworkInterfaces())){
                            if(!Discovery.usb(n.getName()))continue;
                            msg=n.getName()+" found, waiting for IPv4. Start the NCM helper (see README).";
                            if(!n.isUp())continue;
                            for(InterfaceAddress a:n.getInterfaceAddresses()){
                                InetAddress ip=a.getAddress();
                                if(!(ip instanceof Inet4Address)||!(ip.isSiteLocalAddress()||ip.isLinkLocalAddress())||a.getNetworkPrefixLength()<16)continue;
                                current=new Link(ip,a.getNetworkPrefixLength(),this::log,this);
                                current.onEnd=()->{stopService(new Intent(this,Cast.class));log("Display disconnected");};
                                current.start(n,true);
                                if(!running||Thread.currentThread().isInterrupted())return;
                                link=current;Cast.active=current;
                                msg="Discovery started on "+n.getName()+(Discovery.carRange(ip)?"":". Cars expect 192.168.2-127.x, not "+ip.getHostAddress());break outer;
                            }
                        }
                        log(msg);
                    }
                    if(SystemClock.elapsedRealtime()>until){log("No active display after 5 minutes");break;}
                    Thread.sleep(1000);
                }
            }catch(InterruptedException ignored){}catch(Exception e){log("USB: "+e);}
            finally{
                if(current!=null)current.close();
                Thread self=Thread.currentThread();
                ui.post(()->{if(worker==self){running=false;worker=null;link=null;Cast.active=null;getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);start.setText("Start USB link");}});
            }
        });worker.start();
    }
    void stopLink(){
        running=false;if(worker!=null)worker.interrupt();worker=null;
        if(link!=null){link.close();link=null;}
        Cast.active=null;stopService(new Intent(this,Cast.class));
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        start.setText("Start USB link");
    }
    protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==8&&result==RESULT_OK&&data!=null&&link!=null&&link.live)
            startForegroundService(new Intent(this,Cast.class).putExtra("grant",data));
    }
    protected void onResume(){super.onResume();foreground=true;}
    protected void onPause(){foreground=false;super.onPause();}
    protected void onDestroy(){if(presentation!=null)presentation.dismiss();if(vd!=null)vd.release();if(reader!=null)reader.close();ui.removeCallbacksAndMessages(null);stopLink();super.onDestroy();}
}

