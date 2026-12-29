package dev.orethium.portfolio;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.json.JSONArray;
import org.json.JSONObject;

/** Foreground-only viewer. Trusts the operator's local reader for replay and signatures. */
public final class MainActivity extends Activity {
    private static final int NAVY=0xff080f20, BLUE=0xff182648, MINT=0xff5eefd1,
            WHITE=0xfff1f5ff, MUTED=0xffb3c7e9, GOLD=0xffffce75, EDGE=0xff374969;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private Future<?> pending;
    private LinearLayout form, results, page, controls;
    private EditText walletField, genesisField;
    private TextView status, details;
    private Button refresh;
    private String address, pin, lastTip;
    private long lastHeight=-1;
    private int generation;
    private boolean active;
    private final Runnable timer=() -> update(false);

    private int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private GradientDrawable card(int top,int bottom,int edge,int corners){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{top,bottom});
        g.setCornerRadius(dp(corners)); g.setStroke(dp(1),edge);
        return g;
    }
    private LinearLayout panel(LinearLayout parent,int color){
        LinearLayout p=new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16),dp(14),dp(16),dp(14));
        p.setBackground(card(color,0xff121a34,EDGE,17));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.setMargins(0,dp(12),0,0);
        parent.addView(p,params);
        return p;
    }
    private TextView line(LinearLayout parent,String value,int size,int color){
        TextView t=new TextView(this);
        t.setText(value); t.setTextColor(color); t.setTextSize(size);
        t.setTypeface(Typeface.MONOSPACE); t.setPadding(0,dp(3),0,dp(3));
        parent.addView(t); return t;
    }
    private EditText field(String label,String hint){
        line(form,label,12,MINT);
        EditText e=new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setSingleLine(); e.setHint(hint); e.setContentDescription(label);
        e.setTextSize(14); e.setTypeface(Typeface.MONOSPACE);
        e.setHintTextColor(MUTED); e.setTextColor(WHITE);
        e.setBackground(card(NAVY,NAVY,EDGE,10)); e.setPadding(dp(10),0,dp(10),0);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        e.setSaveEnabled(false);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(50));
        lp.setMargins(0,dp(3),0,dp(12)); form.addView(e,lp);
        return e;
    }
    private Button button(LinearLayout parent,String text,boolean primary,View.OnClickListener listener){
        Button b=new Button(this);
        b.setText(text); b.setTextSize(13); b.setTextColor(primary?NAVY:MUTED);
        b.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        b.setBackground(primary?card(MINT,0xff88dfff,MINT,13):card(BLUE,NAVY,EDGE,13));
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(48));
        lp.setMargins(0,dp(9),0,0); parent.addView(b,lp); return b;
    }

    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        FrameLayout frame=new FrameLayout(this); frame.setBackgroundColor(NAVY);
        if(Build.VERSION.SDK_INT>=35) frame.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets edges=insets.getInsets(WindowInsets.Type.systemBars() |
                    WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(edges.left,edges.top,edges.right,edges.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(frame);
        ScrollView scroll=new ScrollView(this); frame.addView(scroll);
        page=new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18),dp(20),dp(18),dp(26)); scroll.addView(page);
        line(page,"ORETHIUM   /   LOCAL DEVNET",12,GOLD);
        TextView title=line(page,"OTH PORTFOLIO",24,WHITE);
        android.graphics.drawable.Drawable icon=getDrawable(getApplicationInfo().icon);
        if(icon!=null){
            icon.setBounds(0,0,dp(32),dp(32));
            title.setCompoundDrawables(null,null,icon,null);
        }
        line(page,"READ ONLY    •    127.0.0.1:19749",12,MINT);
        form=panel(page,BLUE);
        walletField=field("PUBLIC WALLET ADDRESS","OTH…   •   Case sensitive");
        genesisField=field("TRUSTED GENESIS HASH","64 hexadecimal characters");
        line(form,"USE THE HASH FROM YOUR NODE OPERATOR. NEVER ENTER A RECOVERY PHRASE, PASSWORD OR PRIVATE KEY.",12,MUTED);
        button(form,"WATCH ADDRESS  →",true,v->connect());
        details=line(page,"",12,MUTED); details.setVisibility(View.GONE);
        controls=new LinearLayout(this);
        page.addView(controls);
        refresh=button(controls,"REFRESH NOW",true,v->update(true));
        Button forget=button(controls,"FORGET",false,v->forget());
        LinearLayout.LayoutParams left=new LinearLayout.LayoutParams(0,dp(48),1.6f);
        left.setMargins(0,dp(9),dp(8),0);
        refresh.setLayoutParams(left);
        LinearLayout.LayoutParams right=new LinearLayout.LayoutParams(0,dp(48),1f);
        right.setMargins(0,dp(9),0,0);
        forget.setLayoutParams(right);
        controls.setVisibility(View.GONE);
        status=line(page,"",12,GOLD); status.setPadding(0,dp(14),0,dp(4));
        results=new LinearLayout(this); results.setOrientation(LinearLayout.VERTICAL);
        page.addView(results);
        line(page,"",4,MUTED);
        line(page,"USB   /   ADB REVERSE TCP:19749 TCP:19749",11,MINT);
        line(page,"UPDATES EVERY 5 SECONDS WHILE OPEN. THE LOCAL READER CHECKS BLOCKS. THIS APP CANNOT SIGN OR SEND.",12,MUTED);
    }

    // Shape check only. The reader still checks the address checksum against the network.
    static boolean hasWalletShape(String value){
        if(value == null || value.length() != 61 || !value.startsWith("OTH")) return false;
        boolean mixed = false;
        for(int i = 3; i < value.length(); i++){
            char c = value.charAt(i);
            if(i == 54 && c != 'A' && c != 'Q' && c != 'a' && c != 'q') return false;
            if(c >= 'a' && c <= 'z') mixed = true;
            else if(!(c >= 'A' && c <= 'Z') && !(c >= '2' && c <= '7')) return false;
        }
        return mixed;
    }

    private void connect(){
        if(walletField.length() > 128 || genesisField.length() > 128){
            status.setText("ADDRESS OR GENESIS HASH TOO LONG.");return;
        }
        String a=walletField.getText().toString().trim();
        String p=genesisField.getText().toString().trim().toLowerCase(Locale.ROOT);
        if(!hasWalletShape(a)){
            status.setText("CHECK YOUR MIXED-CASE PUBLIC OTH ADDRESS.");return;
        }
        if(!p.matches("[a-f0-9]{64}")){
            status.setText("CHECK THE 64-CHARACTER GENESIS HASH.");return;
        }
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(page.getWindowToken(),0);
        address=a; pin=p;
        cancel();
        walletField.setText(""); genesisField.setText(""); form.setVisibility(View.GONE);
        details.setText(a+"\nGENESIS   "+p.substring(0,12)+"…"+p.substring(56));
        details.setVisibility(View.VISIBLE); controls.setVisibility(View.VISIBLE);
        update(true);
    }
    private void forget(){
        cancel(); address=null;pin=null;lastTip=null;lastHeight=-1;
        results.removeAllViews(); details.setText("");status.setText("");
        details.setVisibility(View.GONE); controls.setVisibility(View.GONE);
        form.setVisibility(View.VISIBLE);
    }
    private void cancel(){
        generation++; main.removeCallbacks(timer);
        if(pending!=null) pending.cancel(true);
        pending=null; refresh.setEnabled(true);
    }
    @Override protected void onResume(){super.onResume();active=true;update(true);}
    @Override protected void onPause(){active=false;cancel();results.removeAllViews();super.onPause();}
    @Override protected void onDestroy(){worker.shutdownNow();super.onDestroy();}

    private void update(boolean manual){
        if(!active||address==null||pending!=null)return;
        main.removeCallbacks(timer); refresh.setEnabled(false);
        if(manual){status.setTextColor(MUTED);status.setText("CHECKING LOCAL READER…");}
        final int check=generation;
        final String a=address,p=pin;
        pending=worker.submit(()->{
            Snapshot snap=null;
            String error="READER OFFLINE   /   CHECK USB & ADB REVERSE";
            try {snap=Reader.read(a,p);}
            catch(Rejected e){error=e.getMessage();}
            catch(IOException e){/* Local connection unavailable. */}
            catch(Exception e){error="INVALID READER RESPONSE";}
            final String message=error;
            final Snapshot loaded=snap;
            main.post(()->{
                if(check!=generation||!active)return;
                pending=null; refresh.setEnabled(true);
                if(loaded==null||loaded.height<lastHeight||
                        (loaded.height==lastHeight&&lastTip!=null&&!loaded.tip.equals(lastTip))){
                    results.removeAllViews();
                    status.setTextColor(GOLD);
                    status.setText((loaded==null?message:"CHAIN TIP CHANGED UNEXPECTEDLY")+"\nRETRY IN 5 SECONDS");
                }else{
                    status.setTextColor(MINT);
                    status.setText("BLOCK #"+loaded.height+"   /   CHECKED "+
                            new SimpleDateFormat("HH:mm:ss",Locale.ROOT).format(new Date()));
                    if(!loaded.tip.equals(lastTip)||results.getChildCount()==0) display(loaded);
                    lastHeight=loaded.height;lastTip=loaded.tip;
                }
                main.postDelayed(timer,5000);
            });
        });
    }
    private void display(Snapshot snap){
        results.removeAllViews();
        LinearLayout balance=panel(results,0xff154254);
        line(balance,snap.orderEscrow==null?"WITH VESTING   /   OTH":"WITH VESTING AND ORDERS   /   OTH",12,MINT);
        line(balance,snap.total,23,WHITE);
        pair(balance,"AVAILABLE",snap.liquid,MUTED);
        pair(balance,"STAKED",snap.staked,GOLD);
        pair(balance,"VESTING",snap.vesting,GOLD);
        if(snap.orderEscrow!=null)pair(balance,"ORDER ESCROW",snap.orderEscrow,GOLD);
        pair(balance,"LAST NONCE",Long.toString(snap.nonce),MUTED);
        if (!address.equals(snap.controller)) {
            line(balance,"SIGNING AUTHORITY CHANGED",12,GOLD);
            line(balance,snap.controller,12,WHITE);
        }
        LinearLayout tokens=panel(results,0xff30274d);
        line(tokens,snap.symbols.size()+" TOKENS    /    "+snap.nfts+" NFTS",13,MINT);
        if(snap.symbols.isEmpty())line(tokens,"NO TOKEN BALANCES",13,MUTED);
        for(String[] row:snap.rows){
            View separator=new View(this);separator.setBackgroundColor(EDGE);
            LinearLayout.LayoutParams gap=new LinearLayout.LayoutParams(-1,dp(1));
            gap.setMargins(0,dp(6),0,dp(6));tokens.addView(separator,gap);
            pair(tokens,row[0],row[1],WHITE);
            if(row[2]!=null || row[3]!=null) pair(tokens,"AVAILABLE",row[4],MUTED);
            if(row[2]!=null)pair(tokens,"OTHER LOCKS",row[2],GOLD);
            if(row[3]!=null)pair(tokens,"VESTING",row[3],GOLD);
        }
    }
    private void pair(LinearLayout parent,String text,String amount,int color){
        LinearLayout pair=new LinearLayout(this);
        parent.addView(pair);
        TextView label=line(pair,text,13,color==WHITE?MINT:color);
        label.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1f));
        TextView value=line(pair,amount,13,color);
        value.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1.25f));
        value.setGravity(Gravity.END);
    }

    private static final class Snapshot {
        String total,liquid,staked,vesting,orderEscrow,tip,controller;
        long height,nfts,nonce;
        final HashSet<String> symbols=new HashSet<>();
        final java.util.List<String[]> rows=new java.util.ArrayList<>();
    }
    private static final class Rejected extends Exception {
        Rejected(String message){super(message);}
    }
    private static final class Reader {
        private static final String HOST="127.0.0.1";
        private static final int PORT=19749;
        private static final String WRONG="UNEXPECTED READER DATA";
        private static void check(boolean ok,String why)throws Rejected{
            if(!ok)throw new Rejected(why);
        }
        private static JSONObject get(String path)throws Exception{
            if(Thread.currentThread().isInterrupted())throw new IOException();
            URL url=new URL("http",HOST,PORT,path);
            check(HOST.equals(url.getHost())&&url.getPort()==PORT&&"http".equals(url.getProtocol())
                    &&url.getUserInfo()==null&&url.getRef()==null,WRONG);
            HttpURLConnection c=(HttpURLConnection)url.openConnection(Proxy.NO_PROXY);
            try{
                c.setRequestMethod("GET");c.setInstanceFollowRedirects(false);c.setUseCaches(false);
                c.setConnectTimeout(2300);c.setReadTimeout(2800);
                c.setRequestProperty("Accept","application/json");
                c.setRequestProperty("Connection","close"); // Never retain an old bridge after ADB disconnects.
                int code=c.getResponseCode();
                check(code!=400,"CHECK PUBLIC ADDRESS & CASE");
                check(code==200&&c.getContentType()!=null&&
                        c.getContentType().split(";")[0].trim().equalsIgnoreCase("application/json"),
                        "READER REFUSED REQUEST");
                ByteArrayOutputStream buf=new ByteArrayOutputStream();
                try(InputStream in=c.getInputStream()){
                    byte[] chunk=new byte[8192];
                    for(int n;(n=in.read(chunk))!=-1;){
                        if(Thread.currentThread().isInterrupted())throw new IOException();
                        check(buf.size()+n<=262144,WRONG);
                        buf.write(chunk,0,n);
                    }
                }
                return new JSONObject(new String(buf.toByteArray(),StandardCharsets.UTF_8));
            } finally {c.disconnect();}
        }
        private static long number(JSONObject o,String field)throws Exception{
            Object n=o.get(field);
            check(n instanceof Integer||n instanceof Long,WRONG);
            long v=((Number)n).longValue();
            check(v>=0&&v<=9007199254740991L,WRONG);
            return v;
        }
        private static String amount(long n){
            return new java.text.DecimalFormat("#,##0.######",
                    java.text.DecimalFormatSymbols.getInstance(Locale.US)).format(BigDecimal.valueOf(n,6));
        }
        private static void identity(JSONObject status,String pin)throws Exception{
            check("OTH-NETWORK-1".equals(status.get("format"))&&Boolean.TRUE.equals(status.get("readOnly"))
                    &&Boolean.TRUE.equals(status.get("testnet"))&&Boolean.FALSE.equals(status.get("publicLaunch"))
                    &&"orethium-local-1".equals(status.get("chainId"))&&"OTH".equals(status.get("symbol"))
                    &&number(status,"decimals")==6,"EXPECTED LOCAL READ-ONLY DEVNET");
            check(pin.equals(status.get("genesis")),"GENESIS HASH MISMATCH");
            check(Boolean.TRUE.equals(status.get("connected")),"READER OUT OF SYNC");
        }
        private static void asset(JSONObject a,String network,boolean nativeCoin,Snapshot snap)throws Exception{
            String sym=a.getString("symbol");
            check(sym.matches("[A-Z][A-Z0-9]{1,11}")&&("OTH".equals(sym)==nativeCoin)
                    &&Boolean.valueOf(nativeCoin).equals(a.get("native"))&&number(a,"decimals")==6
                    &&("orethium:"+network+":"+sym).equals(a.get("id")),WRONG);
            long liquid=number(a,"liquid"),locked=number(a,nativeCoin?"staked":"locked"),total=number(a,"balance");
            check(liquid+locked==total&&total<=number(a,"supply"),WRONG);
            long vesting=number(a,"vesting");
            if(nativeCoin){
                long full=number(a,"balanceWithVesting");
                // Reader 0.11 reports resting buy orders separately. The 0.10
                // protocol had no limit orders and omits this field.
                long escrow=a.has("orderEscrow")?number(a,"orderEscrow"):0;
                check(total+vesting==full&&full+escrow<=number(a,"supply"),WRONG);
                snap.orderEscrow=escrow==0?null:amount(escrow);
                snap.total=amount(full+escrow);snap.liquid=amount(liquid);snap.staked=amount(locked);
                snap.vesting=amount(vesting);
            }else{
                check(snap.symbols.add(sym)&&vesting<=locked,WRONG);
                snap.rows.add(new String[]{sym,amount(total),locked>vesting?amount(locked-vesting):null,
                    vesting>0?amount(vesting):null,amount(liquid)});
            }
        }
        static Snapshot read(String address,String pin)throws Exception{
            JSONObject status=get("/api/status");
            identity(status,pin); // Do not disclose the watched address until the pin matches.
            String network=status.getString("network");
            Snapshot snap=new Snapshot();
            snap.height=number(status,"height");snap.tip=status.getString("tip");
            check(network.matches("[a-f0-9]{64}")&&snap.tip.matches("[a-f0-9]{64}"),WRONG);
            int offset=0;long count=-1;
            do{
                JSONObject page=get("/api/portfolio/"+address+"?limit=100&offset="+offset);
                check(network.equals(page.get("network"))&&address.equals(page.get("address")),WRONG);
                check(snap.tip.equals(page.get("tip"))&&snap.height==number(page,"height"),"NEW BLOCK DURING UPDATE");
                JSONObject tokens=page.getJSONObject("tokens");
                if(offset==0){
                    asset(page.getJSONObject("native"),network,true,snap);
                    snap.nonce=number(page,"nonce");
                    snap.controller=page.getString("controller");
                    check(snap.controller.matches("OTH[A-Za-z2-7]{51}[AQaq][A-Za-z2-7]{6}"),WRONG);
                    snap.nfts=number(page,"nfts");
                    count=number(tokens,"total");
                    check(count<=1000,"OVER 1,000 TOKENS   /   USE EXPLORER");
                }
                check(snap.nonce==number(page,"nonce")&&snap.controller.equals(page.get("controller")),WRONG);
                JSONArray items=tokens.getJSONArray("items");
                check(number(tokens,"total")==count&&number(tokens,"offset")==offset&&
                        items.length()==Math.min(100,count-offset),WRONG);
                for(int i=0;i<items.length();i++)asset(items.getJSONObject(i),network,false,snap);
                offset+=items.length();
            }while(offset<count);
            return snap;
        }
    }
}
