package local.aygobridge;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.AudioManager;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public class Dashboard extends Activity {
    int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    LinearLayout box(int direction){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(direction);
        l.setGravity(Gravity.CENTER);
        return l;
    }
    void add(LinearLayout parent,View child,int size,float weight){
        boolean row=parent.getOrientation()==LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(row?size:-1,row?-1:size,weight);
        lp.setMargins(dp(5),dp(5),dp(5),dp(5));
        parent.addView(child,lp);
    }
    TextView label(String s,int size,int color){
        TextView t=new TextView(this);
        t.setText(s);t.setTextColor(color);t.setTextSize(size);t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.create("sans-serif-medium",0));
        t.setSingleLine(true);
        t.setAutoSizeTextTypeUniformWithConfiguration(11,size,1,2);
        return t;
    }
    void tile(View view,int bg){
        GradientDrawable g=new GradientDrawable();
        g.setColor(bg);g.setCornerRadius(dp(22));
        view.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x44ffffff),g,null));
        view.setFocusable(true);
    }
    void launch(String pkg){
        try {
            Intent i=getPackageManager().getLaunchIntentForPackage(pkg);
            if(i==null)throw new ActivityNotFoundException();
            ActivityOptions o=ActivityOptions.makeBasic().setLaunchDisplayId(getDisplay().getDisplayId());
            startActivity(i,o.toBundle());
        } catch(RuntimeException e){
            Toast.makeText(this,"Cannot open "+pkg+" on this display",Toast.LENGTH_LONG).show();
        }
    }
    void app(LinearLayout row,String name,String pkg,int color){
        LinearLayout card=box(1);tile(card,color);
        card.setContentDescription(name);
        ImageView icon=new ImageView(this);
        try {icon.setImageDrawable(getPackageManager().getApplicationIcon(pkg));}
        catch(Exception ignored){icon.setImageResource(android.R.drawable.ic_menu_compass);}
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setAdjustViewBounds(true);
        icon.setMaxHeight(dp(88));
        icon.setPadding(0,dp(12),0,dp(8));
        add(card,icon,0,1);
        add(card,label(name,22,Color.WHITE),dp(48),0);
        card.setPadding(dp(6),dp(8),dp(6),dp(14));
        card.setOnClickListener(v->launch(pkg));add(row,card,0,1);
    }
    void key(LinearLayout row,String name,int code,boolean main){
        TextView b=label(name,18,main?0xff082129:Color.WHITE);
        tile(b,main?0xff75e3cc:0xff1a2a3b);
        b.setOnClickListener(v->{
            AudioManager audio=getSystemService(AudioManager.class);
            audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN,code));
            audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP,code));
        });
        add(row,b,0,1);
    }
    public void onCreate(Bundle state){
        super.onCreate(state);
        // Already open: go back to it, because closing the USB page would drop the car link.
        if(!isTaskRoot()&&getDisplay().getDisplayId()==0){finish();return;}
        LinearLayout base=box(1);base.setBackgroundColor(0xff09131f);
        setContentView(base);
        base.setOnApplyWindowInsetsListener((v,w)->{
            Insets i=w.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(i.left+dp(12),i.top+dp(6),i.right+dp(12),i.bottom+dp(10));return w;
        });
        LinearLayout head=box(0),apps=box(0),player=box(0);
        TextView title=label("AygoBridge",24,0xff75e3cc);
        title.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        add(head,title,0,1);
        TextView usb=label("USB link",16,Color.WHITE);
        tile(usb,0xff1d385c);
        usb.setOnClickListener(v->startActivity(new Intent(this,UsbCheck.class)));
        add(head,usb,dp(100),0);
        TextClock clock=new TextClock(this);clock.setFormat12Hour("HH:mm");clock.setFormat24Hour("HH:mm");
        clock.setTextSize(24);clock.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
        add(head,clock,dp(104),0);add(base,head,dp(58),0);
        app(apps,"Google Maps","com.google.android.apps.maps",0xff203d42);
        app(apps,"Flitsmeister","nl.flitsmeister",0xff1d385c);
        app(apps,"Spotify","com.spotify.music",0xff183c32);
        add(base,apps,0,1);
        key(player,"Previous",88,false);key(player,"Play / pause",85,true);key(player,"Next",87,false);
        add(base,player,dp(86),0);
        if(state==null && getDisplay().getDisplayId()==0)startActivity(new Intent(this,UsbCheck.class));
        if(getIntent().getBooleanExtra("checkProtocol",false))new Thread(()->{
            try{
                ProtocolCheck.run();
                
                android.util.Log.i("AygoCheck","Standalone protocol passed");
            }catch(Exception e){android.util.Log.e("AygoCheck","Protocol check failed",e);}
        }).start();
    }
}

