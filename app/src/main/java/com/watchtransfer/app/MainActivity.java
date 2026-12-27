package com.watchtransfer.app;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** Phone-only installer. Every new target is explicitly confirmed before sending an APK. */
public final class MainActivity extends Activity {
    private static final int BG=0xfff5f6f2, WHITE=0xffffffff, INK=0xff162924, MUTED=0xff50635d, GREEN=0xff145c4d, PALE=0xffe1efdf, LINE=0xffdce4dd, RED=0xffa13c31;
    private static final int PICK_APK=101;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService work=Executors.newSingleThreadExecutor();
    private Discovery discovery;
    private List<Discovery.Device> devices=List.of();
    private android.content.SharedPreferences prefs;
    private LinearLayout body, statusPanel;
    private TextView watchTitle, watchDetail, fileTitle, fileDetail, stageText, resultText, recentText;
    private Button findBtn, pairBtn, manualBtn, chooseBtn, sendBtn, cancelBtn;
    private ProgressBar progress;
    private File apk;
    private EditText pendingPairAddress;
    private String packageName="", label="", version="", model="";
    private TransferCore.Endpoint selected;
    private String selectedService="";
    private boolean busy, destroyed, paired;
    private volatile boolean cancelled;
    private volatile AdbClient activeClient;
    private int lastPercent=-2;
    private long lastStageAt;
    private String lastStage="";
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!busy || destroyed) return;
            if (SystemClock.elapsedRealtime()-lastStageAt > 90_000 && !cancelled) {
                cancelled=true; stage("Connection stalled — stopping…",-1); closeTransport();
            }
            main.postDelayed(this,5000);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state); prefs=getSharedPreferences("watch",MODE_PRIVATE);
        paired=prefs.getBoolean("paired",false);
        buildUi();
        discovery=new Discovery(this, d -> {
            devices=d;refreshWatch();
            if(pendingPairAddress!=null&&pendingPairAddress.getText().length()==0) {
                var pairOptions=d.stream().filter(x->x.type().equals(Discovery.PAIR)).collect(java.util.stream.Collectors.toList());
                if(pairOptions.size()==1)pendingPairAddress.setText(pairOptions.get(0).endpoint().toString());
            }
        });
        if (state!=null) {
            String file=state.getString("apk");
            if(file!=null) {
                File candidate=new File(getCacheDir(),new File(file).getName());
                if(candidate.isFile()) { apk=candidate; packageName=state.getString("package",""); label=state.getString("label",""); version=state.getString("version",""); }
            }
        }
        refreshFile(); refreshWatch(); refreshRecent();
        if (state==null) handleShare(getIntent());
    }
    @Override protected void onStart() { super.onStart(); discovery.start(); }
    @Override protected void onStop() { discovery.stop(); super.onStop(); }
    @Override protected void onDestroy() {
        destroyed=true; cancelled=true; main.removeCallbacksAndMessages(null); closeTransport(); work.shutdownNow(); super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle s) {
        super.onSaveInstanceState(s);
        if(apk!=null) { s.putString("apk",apk.getName()); s.putString("package",packageName); s.putString("label",label); s.putString("version",version); }
    }
    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); handleShare(intent); }
    @SuppressWarnings("deprecation") private void handleShare(Intent intent) {
        if(intent==null) return;
        Uri uri=null;
        if(Intent.ACTION_SEND.equals(intent.getAction())) uri=intent.getParcelableExtra(Intent.EXTRA_STREAM);
        else if(Intent.ACTION_VIEW.equals(intent.getAction())) uri=intent.getData();
        if(uri!=null) {
            if(busy) { toast("Finish the current operation, then share the APK again."); return; }
            loadApk(uri);
        }
    }
    private int dp(float n) { return (int)(n*getResources().getDisplayMetrics().density+.5f); }
    private GradientDrawable bg(int color, int radius) { GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g; }
    private TextView text(String value, int sp, int color, boolean bold) {
        TextView v=new TextView(this);v.setText(value);v.setTextSize(sp);v.setTextColor(color);v.setLineSpacing(dp(2),1);
        if(bold) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); return v;
    }
    private LinearLayout column() { LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l; }
    private LinearLayout card() { LinearLayout c=column();c.setBackground(bg(WHITE,22));c.setPadding(dp(19),dp(17),dp(19),dp(17));return c; }
    private void add(LinearLayout parent, View child, int top) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(top);parent.addView(child,p);
    }
    private Button button(String name, boolean primary, Runnable action) {
        Button b=new Button(this); b.setAllCaps(false);b.setText(name);b.setTextSize(15);b.setTextColor(primary?WHITE:GREEN);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setBackground(bg(primary?GREEN:PALE,14));
        b.setMinHeight(dp(52));b.setPadding(dp(14),dp(12),dp(14),dp(12));b.setOnClickListener(v->action.run());
        return b;
    }
    private void buildUi() {
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        body=column();body.setPadding(dp(20),dp(19),dp(20),dp(26));scroll.addView(body);
        TextView title=text("WatchTransfer",30,INK,true);add(body,title,2);
        add(body,text("Send APKs straight to your watch.",15,MUTED,false),4);
        LinearLayout watch=card(); add(body,watch,23);
        add(watch,text("YOUR WATCH",12,GREEN,true),0);
        watchTitle=text("Galaxy Watch7",23,INK,true);add(watch,watchTitle,5);
        watchDetail=text("Looking for wireless debugging…",14,MUTED,false);add(watch,watchDetail,6);
        findBtn=button("Find my watch",false,this::chooseWatch);add(watch,findBtn,15);
        LinearLayout actions=new LinearLayout(this);actions.setOrientation(LinearLayout.HORIZONTAL);
        pairBtn=button("Pair watch",false,this::showPair);manualBtn=button("Manual connect",false,this::manualConnect);
        LinearLayout.LayoutParams half=new LinearLayout.LayoutParams(0,-2,1);half.rightMargin=dp(6);actions.addView(pairBtn,half);
        actions.addView(manualBtn,new LinearLayout.LayoutParams(0,-2,1));add(watch,actions,8);
        LinearLayout file=card();add(body,file,14);add(file,text("APK TO SEND",12,GREEN,true),0);
        fileTitle=text("Choose an APK",20,INK,true);add(file,fileTitle,7);
        fileDetail=text("Select a watch APK, or share it from a download.",14,MUTED,false);add(file,fileDetail,6);
        chooseBtn=button("Choose APK",false,()->{
            Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,PICK_APK);
        });add(file,chooseBtn,15);
        sendBtn=button("Send to watch",true,this::send);add(body,sendBtn,18);
        statusPanel=card();add(body,statusPanel,14);statusPanel.setVisibility(View.GONE);
        stageText=text("",17,INK,true);add(statusPanel,stageText,0);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);add(statusPanel,progress,10);
        resultText=text("",14,MUTED,false);resultText.setTextIsSelectable(true);add(statusPanel,resultText,8);
        cancelBtn=button("Cancel transfer",false,()->{cancelled=true;stage("Stopping safely…",-1); closeTransport();});add(statusPanel,cancelBtn,12);
        recentText=text("",14,MUTED,false);add(body,recentText,15);
        Button help=button("Setup & troubleshooting",false,this::help);add(body,help,10);
        Button forget=button("Forget pairing",false,this::forget);add(body,forget,8);
        setContentView(scroll);
    }
    private void refreshWatch() {
        if(busy) return;
        String saved=prefs.getString("service","");
        if(!selectedService.isEmpty()) {
            Discovery.Device updated=devices.stream().filter(d->d.type().equals(Discovery.CONNECT)&&d.name().equals(selectedService)).findFirst().orElse(null);
            if(updated!=null) selected=updated.endpoint(); else { selected=null; }
        }
        if(selected==null && paired && !saved.isEmpty()) {
            // Exact remembered service only. Never silently select an unknown discovery target.
            devices.stream().filter(d->d.type().equals(Discovery.CONNECT)&&d.name().equals(saved)).findFirst().ifPresent(d->{selected=d.endpoint();selectedService=d.name();model=prefs.getString("model","Galaxy Watch7");});
        }
        watchTitle.setText(model.isEmpty()?"Galaxy Watch7":model);
        if(selected!=null) watchDetail.setText((paired?"Pairing saved • ":"")+"Watch address ready\n"+selected);
        else watchDetail.setText(paired?"Pairing saved. Enable wireless debugging on your watch to reconnect.":"One-time setup: enable wireless debugging and pair your watch.");
        findBtn.setText(selected==null?"Find my watch":"Change watch");
        pairBtn.setText(paired?"Pair again":"Pair watch"); controls();
    }
    private void refreshFile() {
        fileTitle.setText(apk==null?"Choose an APK":label);
        fileDetail.setText(apk==null?"Select a watch APK, or share it from a download.":version+"  •  "+String.format(Locale.UK,"%.1f MB",apk.length()/1048576d)+"\n"+packageName);
        controls();
    }
    private void refreshRecent() {
        String last=prefs.getString("last","");
        recentText.setText(last.isEmpty()?"No installations yet.": "Last verified install\n"+last);
    }
    private void controls() {
        boolean ready=!busy;
        findBtn.setEnabled(ready);pairBtn.setEnabled(ready);manualBtn.setEnabled(ready);chooseBtn.setEnabled(ready);
        sendBtn.setEnabled(ready&&apk!=null&&selected!=null&&paired);
        sendBtn.setAlpha(sendBtn.isEnabled()?1f:.47f);
        sendBtn.setText(busy?"Working…":"Send to watch");
    }
    private void chooseWatch() {
        List<Discovery.Device> options=devices.stream().filter(d->d.type().equals(Discovery.CONNECT)).collect(java.util.stream.Collectors.toList());
        if(options.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Watch not found yet").setMessage("On your watch, open Settings → Developer options → Wireless debugging. Keep that screen open and make sure both devices use the same Wi-Fi. If discovery is blocked, enter the connection address manually.").setPositiveButton("Try again",(d,w)->{discovery.stop();discovery.start();}).setNeutralButton("Manual address",(d,w)->manualConnect()).setNegativeButton("Close",null).show();return;
        }
        String[] names=options.stream().map(d->d.name()+"\n"+d.endpoint()).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Choose your watch’s address").setItems(names,(dialog,i)->{
            var c=options.get(i);selected=c.endpoint();selectedService=c.name(); model="Galaxy Watch7";
            refreshWatch();
        }).setNegativeButton("Cancel",null).show();
    }
    private EditText field(String hint, String initial, int type) {
        EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setText(initial);e.setInputType(type);return e;
    }
    private LinearLayout dialogBody() { LinearLayout l=column();l.setPadding(dp(24),dp(8),dp(24),dp(8));return l; }
    private void showPair() {
        List<Discovery.Device> options=devices.stream().filter(d->d.type().equals(Discovery.PAIR)).collect(java.util.stream.Collectors.toList());
        LinearLayout layout=dialogBody();
        add(layout,text("On the watch: Wireless debugging → Pair new device. Leave the pairing screen open.",15,INK,false),0);
        EditText address=field("Pairing IP:port",options.size()==1?options.get(0).endpoint().toString():"",InputType.TYPE_CLASS_TEXT);
        add(layout,address,10);pendingPairAddress=address;
        if(options.size()>1) {
            Button pick=button("Choose discovered pairing address",false,()->new AlertDialog.Builder(this).setItems(options.stream().map(x->x.endpoint().toString()).toArray(String[]::new),(d,i)->address.setText(options.get(i).endpoint().toString())).show());add(layout,pick,5);
        }
        EditText code=field("6-digit pairing code","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);add(layout,code,7);
        add(layout,text("This address is for pairing only. The connection port is different.",13,MUTED,false),9);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Pair your watch").setView(layout).setNegativeButton("Cancel",null).setPositiveButton("Pair",null).create();
        dialog.setOnDismissListener(d->pendingPairAddress=null);
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{
            try {
                var ep=TransferCore.Endpoint.parse(address.getText().toString());String pin=code.getText().toString();
                if(!TransferCore.validCode(pin)) { code.setError("Enter all six digits");return; }
                dialog.dismiss();doPair(ep,pin);
            } catch(IllegalArgumentException e){address.setError(e.getMessage());}
        }));dialog.show();
    }
    private void doPair(TransferCore.Endpoint ep,String code) {
        begin("Pairing securely…");
        work.execute(()->{
            try {
                AdbClient client=new AdbClient(this);activeClient=client;
                if(!client.pair(ep.host(),ep.port(),code))throw new IOException("The watch did not accept the pairing code.");
                if(cancelled)throw new InterruptedIOException();
                main.post(()->{
                    paired=true; selected=null;selectedService="";model="";
                    prefs.edit().putBoolean("paired",true).remove("service").remove("model").apply();
                    // A newly paired host can be matched by live discovery if it is unique.
                    var matching=devices.stream().filter(d->d.type().equals(Discovery.CONNECT)&&d.endpoint().host().equals(ep.host())).collect(java.util.stream.Collectors.toList());
                    if(matching.size()==1) { selected=matching.get(0).endpoint();selectedService=matching.get(0).name(); }
                    finish("Paired successfully",selected==null?"Return to the main Wireless debugging screen, then tap Find my watch or enter its connection address.":"Your watch is ready. Choose an APK to send.",true);
                });
            }catch(Exception e){fail("Could not pair","Open a fresh pairing screen, check the six-digit code and pairing port, and try again.",new IOException(e.getClass().getSimpleName()));}
            finally {closeActive();}
        });
    }
    private void manualConnect() {
        LinearLayout l=dialogBody();
        add(l,text("Use the IP address and port on the main Wireless debugging screen — not Pair new device.",15,INK,false),0);
        EditText address=field("Connection IP:port","",InputType.TYPE_CLASS_TEXT);add(l,address,10);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Connect manually").setView(l).setNegativeButton("Cancel",null).setPositiveButton("Use address",null).create();
        d.setOnShowListener(v->d.getButton(-1).setOnClickListener(x->{
            try { selected=TransferCore.Endpoint.parse(address.getText().toString());selectedService="";model="Galaxy Watch7";d.dismiss();refreshWatch();}
            catch(IllegalArgumentException e){address.setError(e.getMessage());}
        }));d.show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request==PICK_APK&&result==RESULT_OK&&data!=null&&data.getData()!=null)loadApk(data.getData());
    }
    private void loadApk(Uri uri) {
        if(busy)return;
        if(!"content".equals(uri.getScheme())) {toast("Choose the APK from your phone’s Files app.");return;}
        begin("Checking APK…");
        work.execute(()->{
            File incoming=null;
            try {
                incoming=File.createTempFile("watchtransfer-",".apk",getCacheDir());
                try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(incoming)){
                    if(in==null)throw new IOException("File cannot be opened.");
                    byte[] buf=new byte[65536];long total=0;int n;
                    while((n=in.read(buf))!=-1){if(cancelled)throw new InterruptedIOException();total+=n;if(total>TransferCore.MAX_APK)throw new IOException("APK exceeds the 512 MB pilot limit.");out.write(buf,0,n);}
                }
                PackageInfo info=getPackageManager().getPackageArchiveInfo(incoming.getAbsolutePath(),0);
                if(info==null||info.applicationInfo==null||!TransferCore.PACKAGE.matcher(info.packageName).matches())throw new IOException("Choose a valid standalone APK, not a ZIP, AAB or split bundle.");
                info.applicationInfo.sourceDir=incoming.getAbsolutePath();info.applicationInfo.publicSourceDir=incoming.getAbsolutePath();
                String newLabel=String.valueOf(info.applicationInfo.loadLabel(getPackageManager()));
                String newPackage=info.packageName,newVersion=info.versionName==null?"Version "+info.getLongVersionCode(): "v"+info.versionName;
                File ready=incoming;incoming=null;
                main.post(()->{
                    if(cancelled||destroyed){ready.delete();if(!destroyed)finish("Cancelled","No APK selected.",false);return;}
                    if(apk!=null)apk.delete();apk=ready; label=newLabel;packageName=newPackage;version=newVersion;refreshFile();
                    finish("APK ready","Only install APKs you trust. Make sure this is the Wear OS build.",true);
                });
            }catch(Exception e){fail("Could not open APK","Try downloading the standalone watch APK again.",e);}
            finally{if(incoming!=null)incoming.delete();}
        });
    }
    private void send() {
        if(busy||apk==null||selected==null||!paired)return;
        var endpoint=selected;String service=selectedService;
        File file=apk;String pkg=packageName,appLabel=label,appVersion=version;
        new AlertDialog.Builder(this).setTitle("Install "+appLabel+"?")
            .setMessage("Send "+appVersion+" to "+endpoint+"? Existing apps will be updated without deleting data, if signed with the same key.")
            .setNegativeButton("Cancel",null).setPositiveButton("Install",(d,w)->{
                begin("Connecting to watch…");
                work.execute(()->{
                    boolean installed=false;
                    try {
                        AdbClient client=new AdbClient(this);activeClient=client;
                        if(!client.connect(endpoint.host(),endpoint.port())&&!client.isConnected())throw new IOException("Could not connect to this address.");
                        checkCancelled();
                        String identity=client.identify();
                        checkCancelled();
                        String savedModel=prefs.getString("model","");
                        String savedService=prefs.getString("service","");
                        if(!savedService.isEmpty()&&savedService.equals(service)&&!savedModel.isEmpty()&&!savedModel.equals(identity))throw new IOException("Watch identity changed. Select and pair the correct watch again.");
                        final int[] priorPercent={-2}; final String[] priorMessage={""};
                        client.install(file,pkg,(message,percent)->{
                            if(cancelled)throw new CancellationException();
                            if(percent!=priorPercent[0]||!message.equals(priorMessage[0])) { priorPercent[0]=percent;priorMessage[0]=message;main.post(()->stage(message,percent)); }
                        });
                        installed=true;checkCancelled();
                        main.post(()->{
                            model=identity; prefs.edit().putString("service",service).putString("model",identity)
                                .putString("last",appLabel+" "+appVersion+" • "+new java.text.SimpleDateFormat("d MMM, HH:mm",Locale.UK).format(new Date())).apply();
                            finish("Installed on your watch","Verified by Android on "+identity+". You can now turn off wireless debugging.",true);refreshRecent();
                        });
                    }catch(Exception e){fail(installed?"Installation confirmation interrupted":"Installation not confirmed",
                        "Keep the watch awake and check the main wireless debugging connection address. If the transfer was interrupted, check the watch before retrying.",e);}
                    finally{closeActive();}
                });
            }).show();
    }
    private void checkCancelled() throws InterruptedIOException {if(cancelled)throw new InterruptedIOException("Cancelled");}
    private void begin(String message) {
        busy=true;cancelled=false;lastPercent=-2;lastStage="";controls();statusPanel.setVisibility(View.VISIBLE);resultText.setText("");stageText.setTextColor(INK);cancelBtn.setVisibility(View.VISIBLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);stage(message,-1);main.removeCallbacks(watchdog);main.postDelayed(watchdog,5000);
    }
    private void stage(String message,int percent) {
        lastStageAt=SystemClock.elapsedRealtime();
        if(percent==lastPercent&&message.equals(lastStage)) return;
        lastPercent=percent;lastStage=message;
        stageText.setText(message+(percent>=0?" "+percent+"%":""));
        progress.setVisibility(View.VISIBLE);progress.setIndeterminate(percent<0);if(percent>=0)progress.setProgress(percent);
    }
    private void finish(String title,String message,boolean ok) {
        if(destroyed)return;
        busy=false; main.removeCallbacks(watchdog);getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        statusPanel.setVisibility(View.VISIBLE);stageText.setText(title);stageText.setTextColor(ok?GREEN:RED);resultText.setText(message);progress.setVisibility(View.GONE);cancelBtn.setVisibility(View.GONE);refreshWatch();refreshFile();
    }
    private void fail(String title,String advice,Exception e) {
        String raw=e.getMessage();if(raw==null||raw.isBlank())raw=e.getClass().getSimpleName();
        String safe=raw.length()>900?raw.substring(0,900):raw;
        main.post(()->finish(cancelled?"Stopped — result not confirmed":title, (cancelled?"If installation had started, check your watch before retrying.":advice+"\n\n"+safe),false));
    }
    private void closeActive() {
        AdbClient client=activeClient;activeClient=null;
        if(client!=null)try{client.close();}catch(Exception ignored){}
    }
    private void closeTransport() {
        AdbClient client=activeClient;
        if(client!=null)new Thread(()->{try{client.disconnect();}catch(Exception ignored){}},"watch-transfer-cancel").start();
    }
    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
    private void help() {
        new AlertDialog.Builder(this).setTitle("Connect your Galaxy Watch7")
          .setMessage("First time\n1. On the watch: Settings → About watch → Software information. Tap Software version five times.\n2. In Settings → Developer options, enable ADB debugging and Wireless debugging. Allow your network.\n3. Keep both devices on the same Wi-Fi. Open Pair new device and enter its pairing address and six-digit code in WatchTransfer.\n\nNext time\nEnable Wireless debugging and tap Find my watch. If discovery fails, enter the current connection address on the main debugging screen. A different port does not mean you must pair again.\n\nIf the watch can’t be found, avoid isolated guest networks, keep the watch awake, and toggle wireless debugging. A hotspot may help. Turn debugging off after installing.")
          .setPositiveButton("Got it",null).show();
    }
    private void forget() {
        if(busy){toast("Finish the current operation first.");return;}
        new AlertDialog.Builder(this).setTitle("Forget this watch?")
            .setMessage("This removes WatchTransfer’s saved pairing key and closes the app. Reopen it to pair again. Also remove WatchTransfer from the paired devices list on your watch.")
            .setNegativeButton("Cancel",null).setPositiveButton("Forget",(d,w)->{
                File identity=new File(getNoBackupFilesDir(),"adb-identity.bin");
                if(identity.exists()&&!identity.delete()){toast("Could not remove saved key.");return;}
                prefs.edit().remove("service").remove("model").remove("paired").commit();
                // The upstream TLS context retains the original key until the process ends.
                // Restart explicitly rather than inadvertently using the forgotten key.
                paired=false;selected=null;selectedService="";model="";
                finishAndRemoveTask();android.os.Process.killProcess(android.os.Process.myPid());
            }).show();
    }
}
