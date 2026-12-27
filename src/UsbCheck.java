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

public class UsbCheck extends Activity {
    final Handler ui=new Handler(Looper.getMainLooper());
    volatile Link link;
    volatile boolean running,foreground;
    TextView status,history;Button start,share;ImageView preview;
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
    CarPanel panel;
    /** Without the helper, an app can only open on the phone itself. */
    void openOnPhone(CarPanel.App app){ui.post(()->{
        if(!foreground){log("Open AygoBridge on the phone, or start the helper");return;}
        try{startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName.unflattenFromString(app.component)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));}
        catch(RuntimeException e){log("Cannot open "+app.name);}
    });}
    public void onCreate(Bundle b){
        super.onCreate(b);
        panel=new CarPanel(this,this::log,this::openOnPhone);
        ScreenProvider.changed=()->{panel.helperChanged();log(ScreenProvider.helper==null?"App screen helper stopped":"App screen helper connected");};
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
        button(l,"Set up without a computer",v->{
            if(Build.VERSION.SDK_INT<31){log("This needs Android 12 or newer");return;}
            // The code is typed into a notification.
            if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},9);
            else pairing();
        });
        share=button(l,"Share one app",v->{
            if(Cast.sharing){stopService(new Intent(this,Cast.class));return;}
            if(link==null||!link.live)return;
            new AlertDialog.Builder(this).setTitle("Share with "+link.owner.getHostAddress()+"?")
            .setMessage("Only continue if the car shows your dashboard. The USB stream is unencrypted. Choose one app in Android?s sharing dialog. Use the phone to operate that app.")
            .setPositiveButton("Choose app",(d,w)->startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),8))
            .setNegativeButton("Cancel",null).show();
        });
        share.setEnabled(false);
        // Above the log, which grows and would push it off the page.
        line(l,"Car screen (tap it to try)",19,Color.WHITE);
        preview=new ImageView(this);preview.setAdjustViewBounds(true);
        l.addView(preview,-1,-2);
        // The preview is live, so the car screen can be tried without a car.
        preview.setOnTouchListener((v,e)->{
            v.getParent().requestDisallowInterceptTouchEvent(true);
            int action=e.getActionMasked()==MotionEvent.ACTION_CANCEL?MotionEvent.ACTION_UP:e.getActionMasked();
            if(action<=MotionEvent.ACTION_MOVE)panel.touch(action,(int)(e.getX()*Rfb.W/v.getWidth()),(int)(e.getY()*Rfb.H/v.getHeight()));
            return true;
        });
        line(l,"Apps you tap in the car open on a separate screen when the helper runs, and on the phone when it does not. With the helper, the phone's sound plays in the car and not on the phone.",15,0xffb3c5d5);
        history=line(l,"Session log",14,0xff99ddd5);
        history.setTextIsSelectable(true);
        button(l,"Copy status",v->getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("AygoBridge",status.getText()+"\n"+events)));
        button(l,"Back to launcher",v->finish());
        Bitmap badge=Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888);Canvas cv=new Canvas(badge);cv.drawColor(0xff183c32);Paint pen=new Paint(1);pen.setTextSize(48);pen.setColor(0xff75e3cc);cv.drawText("A",43,87,pen);java.io.ByteArrayOutputStream data=new java.io.ByteArrayOutputStream();badge.compress(Bitmap.CompressFormat.PNG,100,data);Link.icon=data.toByteArray();ui.post(tick);ui.post(refresh);begin();
    }
    void pairing(){
        new AlertDialog.Builder(this).setTitle("Set up without a computer")
        .setMessage("You do this once.\n\n1. In the settings that open now, turn on Wireless debugging. Tick \"Always allow on this network\".\n2. Tap the words Wireless debugging, then \"Pair device with pairing code\".\n3. Leave that window open, pull down the notifications and type the code at AygoBridge.\n\nThis lets AygoBridge control this phone the way a computer with USB debugging can.")
        .setPositiveButton("Open settings",(d,w)->PairService.begin(this)).setNegativeButton("Cancel",null).show();
    }
    public void onRequestPermissionsResult(int request,String[] names,int[] results){
        if(request!=9)return;
        if(results.length>0&&results[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)pairing();
        else log("Allow notifications for AygoBridge, the pairing code is typed there");
    }
    void log(String s){ui.post(()->{
        if(isDestroyed()||s.equals(last))return;
        android.util.Log.i("AygoCheck",s);
        last=s;events=android.text.format.DateFormat.format("HH:mm:ss",new Date())+"  "+s+"\n"+events;
        if(events.length()>1250)events=events.substring(0,1250);
        history.setText(events);
    });}
    int[] previewed;
    final Runnable refresh=new Runnable(){public void run(){
        if(isDestroyed())return;
        int[] now=panel.pixels();
        if(foreground&&now!=previewed)preview.setImageBitmap(Bitmap.createBitmap(opaque(previewed=now),Rfb.W,Rfb.H,Bitmap.Config.ARGB_8888));
        ui.postDelayed(this,100);
    }};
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
    static int[] opaque(int[] rgb){int[] c=rgb.clone();for(int i=0;i<c.length;i++)c[i]|=0xff000000;return c;}
    Thread worker,keeper;
    void startIfNeeded(){if(!running)begin();}
    void begin(){
        running=true;start.setText("Stop USB link");getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        startForegroundService(new Intent(this,LinkService.class));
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
                            msg=n.getName()+" found, waiting for IPv4. The helper sets it.";
                            if(!n.isUp())continue;
                            for(InterfaceAddress a:n.getInterfaceAddresses()){
                                InetAddress ip=a.getAddress();
                                if(!(ip instanceof Inet4Address)||!(ip.isSiteLocalAddress()||ip.isLinkLocalAddress())||a.getNetworkPrefixLength()<16)continue;
                                current=new Link(ip,a.getNetworkPrefixLength(),this::log,panel);current.speaker=new PhoneSound(this);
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
                ui.post(()->{if(worker==self){running=false;worker=null;if(keeper!=null){keeper.interrupt();keeper=null;}link=null;Cast.active=null;stopService(new Intent(this,LinkService.class));getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);start.setText("Start USB link");}});
            }
        });worker.start();
        // One at a time: the link can stop by itself and be started again.
        if(keeper!=null)keeper.interrupt();
        if(Build.VERSION.SDK_INT>=31){keeper=new Thread(()->SelfStart.keep(getApplicationContext(),this::log),"Helper keeper");keeper.start();}
    }
    void stopLink(){
        running=false;if(worker!=null)worker.interrupt();worker=null;
        if(keeper!=null){keeper.interrupt();keeper=null;}
        if(link!=null){link.close();link=null;}
        Cast.active=null;stopService(new Intent(this,Cast.class));stopService(new Intent(this,LinkService.class));
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        start.setText("Start USB link");
    }
    protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==8&&result==RESULT_OK&&data!=null&&link!=null&&link.live)
            startForegroundService(new Intent(this,Cast.class).putExtra("grant",data));
    }
    protected void onResume(){super.onResume();foreground=true;panel.reload();}
    protected void onPause(){foreground=false;super.onPause();}
    protected void onDestroy(){ScreenProvider.changed=()->{};panel.close();ui.removeCallbacksAndMessages(null);stopLink();super.onDestroy();}
}

