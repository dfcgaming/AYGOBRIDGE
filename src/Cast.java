package local.aygobridge;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import java.nio.ByteBuffer;

public class Cast extends Service {
    static volatile Link active;
    static volatile int[] frame;
    static volatile boolean sharing;
    static volatile String event="";
    MediaProjection mp; VirtualDisplay display; ImageReader reader;
    HandlerThread thread;
    volatile boolean ended;
    public IBinder onBind(Intent i){return null;}
    public int onStartCommand(Intent intent,int flags,int id){
        Link current=active;
        if(current==null||!current.live||intent==null||"stop".equals(intent.getAction())){
            stopSelf();return START_NOT_STICKY;
        }
        try{
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("stream","USB sharing",NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,Cast.class).setAction("stop"),PendingIntent.FLAG_IMMUTABLE);
            startForeground(23,new Notification.Builder(this,"stream").setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentTitle("AygoBridge • USB sharing").setContentText("Tap to stop sharing").setContentIntent(stop).setOngoing(true).build());
            mp=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,intent.getParcelableExtra("grant"));
            mp.registerCallback(new MediaProjection.Callback(){
                public void onStop(){stopSelf();}
            },new Handler(Looper.getMainLooper()));
            thread=new HandlerThread("Frames");thread.start();
            reader=ImageReader.newInstance(Rfb.W,Rfb.H,PixelFormat.RGBA_8888,3);
            reader.setOnImageAvailableListener(r->{
                try(Image im=r.acquireLatestImage()){
                    if(im==null||ended||current!=active||!current.live)return;
                    Image.Plane p=im.getPlanes()[0];ByteBuffer bytes=p.getBuffer();
                    int[] rgb=new int[Rfb.W*Rfb.H];
                    for(int y=0;y<Rfb.H;y++)for(int x=0;x<Rfb.W;x++){
                        int k=y*p.getRowStride()+x*p.getPixelStride();
                        rgb[y*Rfb.W+x]=((bytes.get(k)&255)<<16)|((bytes.get(k+1)&255)<<8)|(bytes.get(k+2)&255);
                    }
                    synchronized(Cast.class){if(!ended&&active==current&&current.live)frame=rgb;}
                }catch(RuntimeException e){if(!ended)stopSelf();}
            },new Handler(thread.getLooper()));
            display=mp.createVirtualDisplay("AygoBridge",Rfb.W,Rfb.H,160,DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,null);
            sharing=true;event="Sharing to USB • View only";
        }catch(Exception e){event="Sharing unavailable: "+e.getClass().getSimpleName();stopSelf();}
        return START_NOT_STICKY;
    }
    public void onDestroy(){
        synchronized(Cast.class){ended=true;frame=null;}
        if(sharing)event="Sharing stopped";
        sharing=false;
        if(display!=null)display.release();
        if(reader!=null)reader.close();
        if(mp!=null)mp.stop();
        if(thread!=null)thread.quitSafely();
        super.onDestroy();
    }
}
