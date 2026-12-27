package com.watchtransfer.app;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** A single primary action that takes the user through setup, selection and installation. */
public final class MainActivity extends Activity {
    private static final int BG=0xfff5f6f2, WHITE=0xffffffff, INK=0xff162924, MUTED=0xff50635d, GREEN=0xff145c4d, PALE=0xffe1efdf, RED=0xffa13c31;
    private static final int PICK_APK=101;
    private static final long STALL_MS=90_000,CANCEL_GRACE_MS=8_000;
    private static final long DISCOVERY_WAIT_MS=13_000,CACHED_DELAY_MS=2_500,RETRY_DELAY_MS=3_500;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService work=Executors.newSingleThreadExecutor();
    private Discovery discovery;
    private List<Discovery.Device> devices=List.of();
    private SharedPreferences prefs;
    private LinearLayout body,statusPanel,apkCard;
    private TextView watchTitle,watchDetail,fileTitle,fileDetail,stageText,resultText,recentText;
    private Button action,options,changeApk,cancelBtn,recoveryBtn;
    private ProgressBar progress;
    private File apk;
    private long versionCode=-1;
    private String packageName="",label="",version="";
    private boolean paired,destroyed,foreground;
    private String preferredService="",pairedHost="",expectedModel="",expectedSerial="";
    private boolean firstConnection,waitingForTarget;
    private int connectionAttempts,savedPort;
    private final Map<TransferCore.Endpoint,Integer> attemptedEndpoints=new HashMap<>();
    private WatchFlow.Candidate lastAttempt;
    private long retrySameAfter;
    private StringBuilder connectionReport=new StringBuilder();
    private String lastVerifiedFile="";
    private long searchGeneration,searchWaitMs=DISCOVERY_WAIT_MS;
    private boolean testTransport,checkMissing,journalCorrupt;
    private volatile PendingInstall pending;
    private WatchFlow.Candidate manual,selected;
    private volatile Operation active;
    private volatile WatchTransport transport;
    private volatile InputStream activeInput;
    private long cancelledAt;
    private int lastPercent=-2;
    private String lastStage="";
    private EditText pairAddress;
    private TextView pairAddressStatus;
    private LinearLayout pairManual;
    private Button pairAddressButton;
    private boolean pairManualOpened,pairPickedManually;
    private EditText pairCode;private String pendingPairCode="";private long pairSearchGeneration;
    private WatchTransport.Factory factory=()->new AdbClient(this);
    private AlertDialog findDialog,pairDialog,manualDialog,recoveryDialog;
    private final Runnable watchdog=new Runnable(){
        @Override public void run(){
            Operation job=active;if(job==null||destroyed)return;
            long now=SystemClock.elapsedRealtime();
            if(!job.cancelled()&&now-job.lastActivity>STALL_MS)requestCancel(job,true);
            if(job.cancelled()&&now-cancelledAt>CANCEL_GRACE_MS){
                stageText.setText("Connection did not respond");
                resultText.setText(WatchFlow.cancelledMessage(job.installStarted())+" Restart WatchTransfer to recover.");
                cancelBtn.setText("Restart WatchTransfer");cancelBtn.setOnClickListener(v->restartApp());
            }
            main.postDelayed(this,1000);
        }
    };
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        prefs=getSharedPreferences("watch",MODE_PRIVATE);
        paired=prefs.getBoolean("paired",false)&&new File(getNoBackupFilesDir(),"adb-identity.bin").isFile();
        preferredService=paired?prefs.getString("service",""):"";
        pairedHost=paired?prefs.getString("host",""):"";
        expectedModel=paired?prefs.getString("model",""):"";
        expectedSerial=paired?prefs.getString("serial",""):"";
        firstConnection=paired&&prefs.getBoolean("first",false);
        savedPort=paired?prefs.getInt("port",0):0;lastVerifiedFile=paired?prefs.getString("verifiedFile",""):"";
        restoreApk();pending=InstallJournal.read(prefs);journalCorrupt=pending==null&&prefs.contains("pending_pkg");
        buildUi();discovery=new Discovery(this,this::updateDevices);
        refresh();refreshRecent();
        if(hasRecovery())showInterrupted();
        if(state==null)handleShare(getIntent());
    }
    @Override protected void onStart(){super.onStart();foreground=true;discovery.start();}
    @Override protected void onStop(){foreground=false;cancelPendingPair();if(waitingForTarget&&active!=null)requestCancel(active,false);discovery.stop();super.onStop();}
    @Override protected void onDestroy(){
        destroyed=true;
        Operation job=active;if(job!=null){job.cancel();interrupt(job);}
        main.removeCallbacksAndMessages(null);work.shutdownNow();super.onDestroy();
    }
    @Override protected void onNewIntent(Intent intent){super.onNewIntent(intent);setIntent(intent);handleShare(intent);}
    @SuppressWarnings("deprecation") private void handleShare(Intent intent){
        if(intent==null)return;
        Uri uri=null;
        if(Intent.ACTION_SEND.equals(intent.getAction())){
            Object value=intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if(value instanceof Uri)uri=(Uri)value;
            else if(intent.getClipData()!=null&&intent.getClipData().getItemCount()==1)uri=intent.getClipData().getItemAt(0).getUri();
        }else if(Intent.ACTION_VIEW.equals(intent.getAction()))uri=intent.getData();
        if(uri!=null){if(active!=null||hasRecovery()){toast("Finish or dismiss the current installation check, then share the APK again.");return;}loadApk(uri);}
    }

    private void restoreApk(){
        String file=prefs.getString("apkFile","");
        if(file.isEmpty()||!file.matches("watchtransfer-[0-9a-zA-Z_-]+\\.apk"))return;
        File candidate=new File(getCacheDir(),file);
        String pkg=prefs.getString("apkPackage","");long vc=prefs.getLong("apkVersionCode",-1);
        if(candidate.isFile()&&candidate.length()>0&&TransferCore.PACKAGE.matcher(pkg).matches()&&vc>=0){
            apk=candidate;packageName=pkg;versionCode=vc;label=prefs.getString("apkLabel",pkg);version=prefs.getString("apkVersion","");
        }
    }
    private void saveApk(){
        prefs.edit().putString("apkFile",apk.getName()).putString("apkPackage",packageName).putLong("apkVersionCode",versionCode)
            .putString("apkLabel",label).putString("apkVersion",version).apply();
    }
    private int dp(float n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private GradientDrawable bg(int color,int radius){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;}
    private TextView text(String value,int sp,int color,boolean bold){
        TextView v=new TextView(this);v.setText(value);v.setTextSize(sp);v.setTextColor(color);v.setLineSpacing(dp(2),1);
        if(bold)v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return v;
    }
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout card(){LinearLayout c=column();c.setBackground(bg(WHITE,20));c.setPadding(dp(18),dp(16),dp(18),dp(16));return c;}
    private void add(LinearLayout parent,View child,int top){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(top);parent.addView(child,p);}
    private Button button(String name,boolean primary,Runnable click){
        Button b=new Button(this);b.setAllCaps(false);b.setText(name);b.setTextSize(16);b.setTextColor(primary?WHITE:GREEN);
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setBackground(bg(primary?GREEN:PALE,14));
        b.setMinHeight(dp(52));b.setPadding(dp(14),dp(12),dp(14),dp(12));b.setOnClickListener(v->click.run());return b;
    }
    private void buildUi(){
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        body=column();body.setPadding(dp(20),dp(16),dp(20),dp(24));scroll.addView(body);
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=text("WatchTransfer",28,INK,true);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        options=button("⋮",false,this::showOptions);options.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,24);options.setPadding(0,0,0,0);options.setGravity(Gravity.CENTER);options.setContentDescription("More options");options.setTag("options");
        header.addView(options,new LinearLayout.LayoutParams(dp(52),dp(52)));add(body,header,0);

        LinearLayout watch=card();add(body,watch,20);
        add(watch,text("YOUR WATCH",12,GREEN,true),0);
        watchTitle=text("Galaxy Watch7",22,INK,true);watchTitle.setTag("watch-title");add(watch,watchTitle,5);
        watchDetail=text("",15,MUTED,false);watchDetail.setTag("watch-status");add(watch,watchDetail,7);

        apkCard=card();add(body,apkCard,12);
        add(apkCard,text("APK TO INSTALL",12,GREEN,true),0);
        fileTitle=text("No APK selected",20,INK,true);fileTitle.setTag("apk-title");add(apkCard,fileTitle,6);
        fileDetail=text("",14,MUTED,false);add(apkCard,fileDetail,5);
        changeApk=button("Choose APK",false,this::pickApk);changeApk.setTag("choose-apk");add(apkCard,changeApk,12);

        action=button("Pair my watch",true,this::primaryAction);action.setTag("primary");add(body,action,16);
        statusPanel=card();statusPanel.setTag("result-panel");add(body,statusPanel,12);statusPanel.setVisibility(View.GONE);
        stageText=text("",17,INK,true);stageText.setTag("stage");stageText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);add(statusPanel,stageText,0);
        progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);progress.setMax(100);add(statusPanel,progress,10);
        resultText=text("",14,MUTED,false);resultText.setTag("result");resultText.setTextIsSelectable(true);add(statusPanel,resultText,7);
        cancelBtn=button("Cancel",false,()->{Operation job=active;if(job!=null)requestCancel(job,false);});cancelBtn.setTag("cancel");add(statusPanel,cancelBtn,10);
        recoveryBtn=button("Enter watch address",false,()->manualConnect(true));recoveryBtn.setTag("recovery");add(statusPanel,recoveryBtn,10);recoveryBtn.setVisibility(View.GONE);
        recentText=text("",13,MUTED,false);add(body,recentText,14);
        setContentView(scroll);
    }
    private List<WatchFlow.Candidate> connections(){
        return devices.stream().filter(d->d.type().equals(Discovery.CONNECT)).map(d->new WatchFlow.Candidate(d.name(),d.endpoint())).toList();
    }
    // One route for both real NSD callbacks and deterministic Android UI tests.
    void updateDevices(List<Discovery.Device> next){
        if(destroyed)return;
        devices=List.copyOf(next);
        refresh();
        updatePairAddress();
        if(findDialog!=null&&findDialog.isShowing()&&selected!=null){findDialog.dismiss();findDialog=null;}
        if(waitingForTarget&&active!=null&&foreground)tryWaitingCandidate(active);
    }
    private void refresh(){
        if((active==null||waitingForTarget)&&paired){
            PendingInstall record=pending;
            selected=record==null?WatchFlow.select(connections(),manual,preferredService,pairedHost,firstConnection||!expectedSerial.isBlank(),expectedSerial):
                WatchFlow.select(connections(),manual,record.service(),record.endpoint().host(),!record.serial().isBlank(),record.serial());
        }else if(!paired)selected=null;
        watchTitle.setText(expectedModel.isBlank()?"Galaxy Watch7":expectedModel);
        if(!paired)watchDetail.setText("One-time setup required.");
        else if(selected!=null)watchDetail.setText(manual!=null?"Manual address ready to connect.":"Watch found · ready to connect.");
        else watchDetail.setText(waitingForTarget?"Looking for your saved watch…":"Pairing saved · enable wireless debugging when needed.");
        PendingInstall record=pending;
        fileTitle.setText(record!=null?record.label():apk==null?"No APK selected":label);
        fileDetail.setText(record!=null?record.version()+" · Installation check needed":apk==null?"Share a downloaded watch APK here, or choose one from Files.":version+" · "+String.format(Locale.UK,"%.1f MB",apk.length()/1048576d));
        WatchFlow.Action next=WatchFlow.next(active!=null,paired,apk!=null,alreadyInstalled(),hasRecovery());
        action.setText(next.label);action.setEnabled(next!=WatchFlow.Action.BUSY);action.setAlpha(action.isEnabled()?1f:.60f);
        // Do not duplicate the main Choose APK action. Choosing a file before pairing remains possible.
        changeApk.setVisibility(next==WatchFlow.Action.CHOOSE||next==WatchFlow.Action.NEXT||hasRecovery()?View.GONE:View.VISIBLE);
        changeApk.setEnabled(active==null);changeApk.setText(apk==null?"Choose APK":"Change APK");
        options.setEnabled(active==null);
    }
    private boolean hasRecovery(){return pending!=null||journalCorrupt;}
    private boolean alreadyInstalled(){return apk!=null&&apk.getName().equals(lastVerifiedFile);}
    private void refreshRecent(){
        String last=prefs.getString("last","");
        recentText.setVisibility(last.isEmpty()?View.GONE:View.VISIBLE);recentText.setText(last.isEmpty()?"":"Last verified version: "+last);
    }
    private void primaryAction(){
        switch(WatchFlow.next(active!=null,paired,apk!=null,alreadyInstalled(),hasRecovery())){
            case PAIR -> showPair();
            case CHOOSE, NEXT -> pickApk();
            case INSTALL, CHECK -> send();
            default -> {}
        }
    }
    private void pickApk(){
        if(active!=null||hasRecovery())return;
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("*/*");i.addCategory(Intent.CATEGORY_OPENABLE);startActivityForResult(i,PICK_APK);
    }
    private void showOptions(){
        if(active!=null)return;
        PopupMenu menu=new PopupMenu(this,options);
        menu.getMenu().add(0,1,0,"Find / change watch");
        menu.getMenu().add(0,2,1,paired?"Pair again":"Pair watch");
        if(paired)menu.getMenu().add(0,3,2,"Enter connection address");
        if(paired&&alreadyInstalled()&&!hasRecovery())menu.getMenu().add(0,6,3,"Install selected APK again");
        if(hasRecovery())menu.getMenu().add(0,7,4,"Dismiss interrupted install");
        menu.getMenu().add(0,4,3,"Help & troubleshooting");
        if(prefs.contains("connectionReport"))menu.getMenu().add(0,8,4,"Copy connection report");
        if(paired||new File(getNoBackupFilesDir(),"adb-identity.bin").exists())menu.getMenu().add(0,5,4,"Forget pairing");
        menu.setOnMenuItemClickListener(item->{switch(item.getItemId()){
            case 1 -> {if(!paired)showPair();else chooseWatch();}
            case 2 -> showPair();
            case 3 -> manualConnect();
            case 4 -> help();
            case 5 -> forget();
            case 6 -> send();
            case 7 -> dismissRecovery();
            case 8 -> copyConnectionReport();
        }return true;});menu.show();
    }
    private void findWatch(){
        if(active!=null)return;
        refresh();if(selected!=null){toast("Watch found.");return;}
        if(!connections().isEmpty()){chooseWatch();return;}
        findDialog=new AlertDialog.Builder(this).setTitle("Looking for your watch…")
            .setMessage("Turn on Wireless debugging on the watch. Keep both devices on the same Wi-Fi. WatchTransfer will find the updated port automatically.")
            .setNeutralButton("Enter address",(d,w)->manualConnect()).setNegativeButton("Close",null).create();
        findDialog.show();discovery.stop();discovery.start();
        main.postDelayed(()->{
            if(destroyed||findDialog==null||!findDialog.isShowing())return;
            if(!connections().isEmpty()){findDialog.dismiss();findDialog=null;chooseWatch();}
            else findDialog.setMessage("Watch not found yet. Check Wi-Fi and keep Wireless debugging open. You can also enter the address from that screen.");
        },6000);
    }
    private void chooseWatch(){
        if(active!=null)return;
        List<WatchFlow.Candidate> list=connections();
        if(list.isEmpty()){findWatch();return;}
        String[] names=list.stream().map(c->c.endpoint().toString()+(c.service().equals(preferredService)?" · saved watch":"")).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Choose the address shown on your watch").setItems(names,(d,i)->{
            WatchFlow.Candidate chosen=list.get(i);
            // Explicitly chosen address wins even if an old service is also advertising.
            manual=chosen;selected=chosen;refresh();
        }).setNeutralButton("Enter address",(d,w)->manualConnect()).setNegativeButton("Cancel",null).show();
    }
    private EditText field(String hint,String initial,int type){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setText(initial);e.setInputType(type);return e;}
    private LinearLayout dialogBody(){LinearLayout l=column();l.setPadding(dp(24),dp(8),dp(24),dp(8));return l;}
    private void showPair(){
        if(active!=null)return;
        LinearLayout l=dialogBody();
        add(l,text("On your watch, open Settings → Developer options → Wireless debugging → Pair new device.",15,INK,false),0);
        EditText code=field("6-digit code","",InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_VARIATION_PASSWORD);pairCode=code;pendingPairCode="";
        code.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(6)});
        code.setTag("pair-code");add(l,code,8);
        pairAddressStatus=text("Looking for pairing address…",14,MUTED,false);add(l,pairAddressStatus,10);
        pairAddressButton=button("Enter address manually",false,()->{
            cancelPendingPair();pairManualOpened=!pairManualOpened;pairManual.setVisibility(pairManualOpened?View.VISIBLE:View.GONE);
            pairAddressButton.setText(pairManualOpened?"Hide address":"Enter address manually");
            if(pairManualOpened)pairAddress.requestFocus();
        });add(l,pairAddressButton,8);
        pairManual=column();pairAddress=field("Pairing IP:port","",InputType.TYPE_CLASS_TEXT);pairAddress.setTag("pair-address");
        add(pairManual,pairAddress,0);add(pairManual,text("Use the address next to the six-digit code, not the main debugging address.",13,MUTED,false),4);
        add(l,pairManual,7);pairManualOpened=false;pairPickedManually=false;pairManual.setVisibility(View.GONE);
        pairAddress.setOnFocusChangeListener((v,focus)->{if(focus)pairPickedManually=true;});
        updatePairAddress();
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Pair your Galaxy Watch").setView(l)
            .setNeutralButton("Setup help",(d,w)->help()).setNegativeButton("Cancel",null).setPositiveButton("Pair",null).create();
        pairDialog=dialog;dialog.setOnDismissListener(d->{pendingPairCode="";pairCode=null;pairDialog=null;pairAddress=null;pairAddressStatus=null;pairManual=null;pairAddressButton=null;});
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            String pin=code.getText().toString();
            if(!TransferCore.validCode(pin)){code.setError("Enter all six digits");return;}
            try{
                TransferCore.Endpoint endpoint=TransferCore.Endpoint.parse(pairAddress.getText().toString());
                dialog.dismiss();doPair(endpoint,pin);
            }catch(IllegalArgumentException e){
                if(!pairManualOpened&&!pairPickedManually&&devices.stream().noneMatch(dv->dv.type().equals(Discovery.PAIR))){
                    pendingPairCode=pin;long pairGeneration=++pairSearchGeneration;pairCode.setEnabled(false);dialog.getButton(-1).setEnabled(false);
                    pairAddressStatus.setText("Finding the pairing address…");
                    main.postDelayed(()->{
                        if(pairDialog==dialog&&pairGeneration==pairSearchGeneration&&!pendingPairCode.isEmpty()){cancelPendingPair();showPairManualAddress();}
                    },8_000);
                }else showPairManualAddress();
            }
        }));dialog.show();
    }
    private void updatePairAddress(){
        if(pairAddress==null||pairAddressStatus==null)return;
        List<Discovery.Device> pairs=devices.stream().filter(d->d.type().equals(Discovery.PAIR)).toList();
        if(!pairPickedManually){
            if(pairs.size()==1){
                pairAddress.setText(pairs.get(0).endpoint().toString());pairAddressStatus.setText("Pairing address found automatically.");
                if(foreground&&pairDialog!=null&&!pendingPairCode.isEmpty()){
                    String pin=pendingPairCode;TransferCore.Endpoint address=pairs.get(0).endpoint();
                    pendingPairCode="";pairDialog.dismiss();doPair(address,pin);
                }
            }else{
                pairAddress.setText("");pairAddressStatus.setText(pairs.isEmpty()?"Looking for pairing address…":"More than one device found. Enter your watch’s pairing address.");
                if(pairs.size()>1&&!pendingPairCode.isEmpty()){cancelPendingPair();showPairManualAddress();}
            }
        }
    }
    private void cancelPendingPair(){
        if(pendingPairCode.isEmpty())return;
        pendingPairCode="";++pairSearchGeneration;
        if(pairCode!=null)pairCode.setEnabled(true);
        if(pairDialog!=null&&pairDialog.getButton(-1)!=null)pairDialog.getButton(-1).setEnabled(true);
    }
    private void showPairManualAddress(){
        if(pairManual==null||pairAddress==null)return;
        pairManualOpened=true;pairManual.setVisibility(View.VISIBLE);pairAddressButton.setText("Hide address");
        pairAddress.setError("Enter the pairing IP:port shown on the watch.");pairAddress.requestFocus();
    }
    private void doPair(TransferCore.Endpoint endpoint,String pin){
        Operation job=begin("Pairing…");
        work.execute(()->{
            job.worker=Thread.currentThread();
            boolean ok=false;
            try{
                job.check();WatchTransport c=factory.create();transport=c;job.check();
                if(!c.pair(endpoint.host(),endpoint.port(),pin))throw new IOException("The watch did not accept the pairing code.");
                job.check();ok=true;
            }catch(Exception ignored){}finally{closeTransport();}
            boolean success=ok;
            main.post(()->{
                if(!current(job))return;
                if(job.cancelled()){finishCancelled(job);return;}
                if(!success){finish(job,"Could not pair","Open a fresh pairing screen and check the six-digit code and pairing address.",false);return;}
                // Persist authorization immediately; connection advertisements often arrive later.
                paired=true;pairedHost=endpoint.host();preferredService="";expectedModel="";expectedSerial="";firstConnection=true;manual=null;savedPort=0;lastVerifiedFile="";
                prefs.edit().putBoolean("paired",true).putString("host",pairedHost).putBoolean("first",true).remove("service").remove("model").remove("serial").remove("port").remove("verifiedFile").apply();
                finish(job,"Paired","Return to the main Wireless debugging screen on your watch.",true);
            });
        });
    }
    private void manualConnect(){manualConnect(false);}
    private void manualConnect(boolean continueAction){
        if(active!=null)return;
        if(!paired){showPair();return;}
        LinearLayout l=dialogBody();
        add(l,text("Use the IP address and port on the main Wireless debugging screen, not Pair new device.",15,INK,false),0);
        EditText address=field("Connection IP:port","",InputType.TYPE_CLASS_TEXT);address.setTag("manual-address");add(l,address,8);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Connection address").setView(l).setNegativeButton("Cancel",null).setPositiveButton(continueAction?(hasRecovery()?"Connect & check":"Connect & install"):"Use address",null).create();
        manualDialog=dialog;dialog.setOnDismissListener(v->{if(manualDialog==dialog)manualDialog=null;});
        dialog.setOnShowListener(v->dialog.getButton(-1).setOnClickListener(x->{
            try{var endpoint=TransferCore.Endpoint.parse(address.getText().toString());manual=new WatchFlow.Candidate("",endpoint);dialog.dismiss();refresh();if(continueAction)send();}
            catch(IllegalArgumentException e){address.setError(e.getMessage());}
        }));dialog.show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(request==PICK_APK&&result==RESULT_OK&&data!=null&&data.getData()!=null)loadApk(data.getData());
    }
    private void loadApk(Uri uri){
        if(active!=null||hasRecovery())return;
        if(!"content".equals(uri.getScheme())){toast("Choose the APK from your phone’s Files app.");return;}
        Operation job=begin("Checking APK…");
        work.execute(()->{
            job.worker=Thread.currentThread();File incoming=null;
            try{
                job.check();incoming=File.createTempFile("watchtransfer-",".apk",getCacheDir());
                try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(incoming)){
                    activeInput=in;if(in==null)throw new IOException("File cannot be opened.");
                    byte[] buf=new byte[65536];long total=0;int n;
                    while((n=in.read(buf))!=-1){job.check();job.lastActivity=SystemClock.elapsedRealtime();total+=n;if(total>TransferCore.MAX_APK)throw new IOException("APK exceeds the 512 MB limit.");out.write(buf,0,n);}
                }finally{activeInput=null;}
                job.check();
                PackageInfo info=getPackageManager().getPackageArchiveInfo(incoming.getAbsolutePath(),PackageManager.GET_SIGNING_CERTIFICATES);
                if(info==null||info.applicationInfo==null||info.signingInfo==null||!TransferCore.PACKAGE.matcher(info.packageName).matches()||info.splitNames!=null&&info.splitNames.length>0)
                    throw new IOException("Choose a valid, signed, standalone watch APK. ZIP, AAB and split bundles are not supported.");
                if(getPackageName().equals(info.packageName))throw new IOException("This is WatchTransfer itself. Install it on your phone, not the watch.");
                info.applicationInfo.sourceDir=incoming.getAbsolutePath();info.applicationInfo.publicSourceDir=incoming.getAbsolutePath();
                String newLabel=String.valueOf(info.applicationInfo.loadLabel(getPackageManager())),newPkg=info.packageName;
                String newVersion=info.versionName==null?"Version "+info.getLongVersionCode():"v"+info.versionName;
                long newCode=info.getLongVersionCode();
                job.check();File ready=incoming;incoming=null;
                main.post(()->{
                    if(!current(job)||job.cancelled()){ready.delete();if(current(job))finishCancelled(job);return;}
                    if(apk!=null)apk.delete();apk=ready;label=newLabel;packageName=newPkg;version=newVersion;versionCode=newCode;saveApk();
                    finish(job,"APK ready","Install only APKs you trust.",true);
                });
            }catch(Exception e){postFailure(job,"Could not open APK",friendly(e));}
            finally{if(incoming!=null)incoming.delete();}
        });
    }
    private void send(){
        if(active!=null||!paired)return;
        if(journalCorrupt){dismissRecovery();return;}
        boolean checking=pending!=null;
        if(!checking&&apk==null)return;
        if(!checking&&(!apk.isFile()||apk.length()==0)){apk=null;refresh();toast("The cached APK is gone. Choose it again.");return;}
        // One explicit Install tap authorizes a bounded search and one verified transfer.
        // Sharing a file or discovering a watch never authorizes installation by itself.
        refresh();
        WatchFlow.Candidate target=selected;
        Operation job=begin(target==null?"Finding your watch…":"Connecting to watch…");
        connectionAttempts=0;checkMissing=false;attemptedEndpoints.clear();lastAttempt=null;retrySameAfter=0;
        connectionReport=new StringBuilder("WatchTransfer 0.5.0 — local connection report\n");
        report("Saved pairing: yes; "+(checking?"version check":"install")+"; discovered="+connections().size());
        if(target!=null)connectAndInstall(job,target);
        else waitForWatch(job,false);
    }
    private void restartDiscovery(){
        if(!testTransport&&foreground){discovery.stop();discovery.start();}
    }
    private void report(String event){
        connectionReport.append(event).append('\n');
        prefs.edit().putString("connectionReport",connectionReport.toString()).apply();
    }
    private void copyConnectionReport(){
        String report=prefs.getString("connectionReport","");
        if(report.isBlank()){toast("No connection attempt yet.");return;}
        android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        clipboard.setPrimaryClip(ClipData.newPlainText("WatchTransfer connection report",report));
        toast("Connection report copied. No addresses, keys or APK contents included.");
    }
    private WatchFlow.Candidate candidateForSearch(boolean allowSame){
        PendingInstall record=pending;
        return WatchFlow.freshCandidate(connections(),manual,record==null?preferredService:record.service(),
            record==null?pairedHost:record.endpoint().host(),record==null?firstConnection||!expectedSerial.isBlank():!record.serial().isBlank(),
            record==null?expectedSerial:record.serial(),attemptedEndpoints,allowSame);
    }
    private void tryWaitingCandidate(Operation job){
        if(!current(job)||!waitingForTarget||job.cancelled()||!foreground)return;
        WatchFlow.Candidate fresh=candidateForSearch(SystemClock.elapsedRealtime()>=retrySameAfter);
        if(fresh!=null)connectAndInstall(job,fresh);
    }
    private void waitForWatch(Operation job,boolean retry){
        if(!current(job)||job.cancelled())return;
        if(!foreground){finish(job,"Stopped","Open WatchTransfer and tap the main action again.",false);return;}
        waitingForTarget=true;long generation=++searchGeneration;
        retrySameAfter=retry?SystemClock.elapsedRealtime()+RETRY_DELAY_MS:0;
        job.lastActivity=SystemClock.elapsedRealtime();
        stageText.setText(retry?"Reconnecting to watch…":"Finding your watch…");
        resultText.setText("Keep Wireless debugging open on the watch. Your pairing is saved.");
        progress.setIndeterminate(true);
        // An address update may have arrived while the failed socket was open.
        // Consume a fresh endpoint before restarting discovery.
        refresh();tryWaitingCandidate(job);
        if(!waiting(job,generation))return;
        if(manual==null)restartDiscovery();
        if(!waiting(job,generation))return;
        recoveryBtn.setText("Enter watch address");recoveryBtn.setVisibility(View.VISIBLE);
        recoveryBtn.setOnClickListener(v->{
            if(!waiting(job,generation))return;
            finish(job,"Connection address needed","Your pairing and APK are saved.",false);
            manualConnect(true);
        });
        main.postDelayed(()->{
            if(!waiting(job,generation))return;
            tryWaitingCandidate(job);
            if(!waiting(job,generation))return;
            // Last known address is only used after a verified serial. A
            // manually entered endpoint is also user-authorized, for this attempt.
            PendingInstall record=pending;
            WatchFlow.Candidate saved=record==null?WatchFlow.savedEndpoint(pairedHost,savedPort,preferredService,expectedSerial):
                WatchFlow.savedEndpoint(record.endpoint().host(),record.endpoint().port(),record.service(),record.serial());
            WatchFlow.Candidate fallback=retry&&lastAttempt!=null&&(manual!=null||!(record==null?expectedSerial:record.serial()).isBlank())?lastAttempt:saved;
            if(fallback!=null&&attemptedEndpoints.getOrDefault(fallback.endpoint(),0)<(retry?2:1))
                connectAndInstall(job,fallback);
        },retry?RETRY_DELAY_MS:CACHED_DELAY_MS);
        main.postDelayed(()->{
            if(!waiting(job,generation))return;
            report("Discovery timed out; pairing retained.");
            finish(job,"Watch not found","Keep Wireless debugging open and both devices on the same private Wi-Fi. Your APK and pairing are saved. Enter the current address from the watch if it isn't found automatically.",false);
            offerAddress();
        },searchWaitMs);
    }
    private boolean waiting(Operation job,long generation){
        return current(job)&&waitingForTarget&&!job.cancelled()&&searchGeneration==generation;
    }
    private void connectAndInstall(Operation job,WatchFlow.Candidate target){
        if(!current(job)||job.cancelled()||!foreground)return;
        waitingForTarget=false;++searchGeneration;connectionAttempts++;
        int prior=attemptedEndpoints.getOrDefault(target.endpoint(),0);
        attemptedEndpoints.put(target.endpoint(),prior+1);lastAttempt=target;
        report("Attempt "+connectionAttempts+": "+(manual!=null?"manual":prior>0?"same endpoint":"new endpoint")+"; discovered="+connections().size());
        recoveryBtn.setVisibility(View.GONE);
        stageText.setText("Connecting to watch…");resultText.setText("Using your saved pairing.");job.lastActivity=SystemClock.elapsedRealtime();
        final PendingInstall recovery=pending;
        final boolean checking=recovery!=null;
        final File file=apk;final String pkg=checking?recovery.pkg():packageName,appLabel=checking?recovery.label():label,appVersion=checking?recovery.version():version;
        final long vc=checking?recovery.versionCode():versionCode;
        final String savedModel=checking?recovery.model():expectedModel,savedSerial=checking?recovery.serial():expectedSerial;
        final int attempt=connectionAttempts;
        work.execute(()->{
            job.worker=Thread.currentThread();WatchTransport.Identity identity=null;Exception failure=null;
            TransferCore.VersionStatus versionPresent=TransferCore.VersionStatus.UNKNOWN;
            boolean verified=false,connecting=false,journalWritten=false;
            try{
                job.check();WatchTransport c=factory.create();transport=c;job.check();
                connecting=true;
                if(!c.connect(target.endpoint().host(),target.endpoint().port())&&!c.isConnected())throw new IOException("Could not connect. Enable Wireless debugging and reopen its main screen.");
                job.check();identity=c.identify();job.check();
                if(!WatchFlow.identityMatches(savedModel,savedSerial,identity.model(),identity.serial()))
                    throw new WatchTransport.IdentityRejected("This is not the previously verified watch. No APK was sent.");
                connecting=false;
                if(checking){
                    updateStage(job,"Checking installed version…",-1);
                    versionPresent=c.checkVersion(pkg,vc);job.check();
                    if(versionPresent==TransferCore.VersionStatus.UNKNOWN)throw new IOException("The watch did not return a complete version check. Try Check installation again.");
                }else{
                    // Durably journal the target and package before a single APK byte is sent.
                    PendingInstall record=new PendingInstall(pkg,vc,file.getName(),appLabel,appVersion,
                        identity.model(),identity.serial(),target.service(),target.endpoint());
                    InstallJournal.write(prefs,record);pending=record;journalWritten=true;job.check();
                    c.install(file,pkg,vc,job,(message,percent)->updateStage(job,message,percent));
                    job.check();verified=true;
                }
            }catch(Exception e){failure=e;}finally{closeTransport();job.worker=null;}
            WatchTransport.Identity actual=identity;boolean ok=verified,written=journalWritten,wasConnecting=connecting;
            Exception error=failure;TransferCore.VersionStatus checked=versionPresent;
            boolean couldRetry=WatchFlow.reconnectAllowed(attempt,connecting,job.cancelled(),job.installStarted(),error);
            main.post(()->{
                if(!current(job))return;
                report(error==null?"Connection and "+(checking?"check":"transfer")+" completed.":(wasConnecting?"Pre-transfer connection failed: ":"Transfer/check failed: ")+error.getClass().getSimpleName()+(authenticationFailure(error)?" (authentication)":""));
                // A confirmed pre-install failure or explicit rejection is safe to retry.
                // Never clear a journal merely because the transport disconnected.
                if(!checking&&written&&!ok&&(!job.installStarted()||error instanceof WatchTransport.InstallRejected))clearRecovery();
                if(job.cancelled()){finishCancelled(job);return;}
                if(checking){
                    if(error!=null){
                        if(couldRetry&&foreground){waitForWatch(job,true);return;}
                        finish(job,"Installation still unconfirmed",friendly(error),false);
                        if(wasConnecting){offerAddress();restartDiscovery();}
                        return;
                    }
                    if(checked==TransferCore.VersionStatus.PRESENT){
                        rememberVerified(actual,target,recovery.fileName(),appLabel,appVersion,true);
                        finish(job,"Requested version is on your watch",appLabel+" "+appVersion+" is present. This check does not prove a fresh reinstall occurred.",true);refreshRecent();
                    }else{
                        checkMissing=true;
                        finish(job,"Requested version not found","The requested version is not present yet. If the watch is still installing, wait and check again. You can explicitly retry if needed.",false);
                        if(file!=null&&recovery.matchesFile(file.getName(),packageName,versionCode))offerRetry();
                    }
                    return;
                }
                if(!ok){
                    if(couldRetry&&foreground){waitForWatch(job,true);return;}
                    if(!job.installStarted()){manual=null;selected=null;}
                    String title=error instanceof WatchTransport.InstallRejected?"Installation rejected":job.installStarted()?"Installation not confirmed":"Could not install";
                    String message=hasRecovery()?friendly(error)+" Use Check installation before retrying.":friendly(error);
                    finish(job,title,message,false);
                    if(!job.installStarted()){if(wasConnecting)offerAddress();restartDiscovery();}
                    return;
                }
                rememberVerified(actual,target,file.getName(),appLabel,appVersion,false);
                finish(job,"Installed on your watch",appLabel+" "+appVersion+" verified. You can turn wireless debugging off.",true);refreshRecent();
            });
        });
    }
    private void rememberVerified(WatchTransport.Identity actual,WatchFlow.Candidate target,String fileName,String appLabel,String appVersion,boolean checked){
        expectedModel=actual.model();expectedSerial=actual.serial();pairedHost=target.endpoint().host();preferredService=target.service().isBlank()?preferredService:target.service();firstConnection=false;manual=null;savedPort=target.endpoint().port();
        lastVerifiedFile=fileName;
        InstallJournal.clear(prefs.edit().putString("model",expectedModel).putString("serial",expectedSerial).putString("host",pairedHost).putString("service",preferredService).putBoolean("first",false)
            .putInt("port",savedPort).putString("verifiedFile",lastVerifiedFile)
            .putString("last",appLabel+" "+appVersion+(checked?" (version present)":"")+" · "+new java.text.SimpleDateFormat("d MMM, HH:mm",Locale.UK).format(new Date()))).apply();
        pending=null;journalCorrupt=false;checkMissing=false;
    }
    private void clearRecovery(){
        InstallJournal.clear(prefs.edit()).apply();
        pending=null;journalCorrupt=false;checkMissing=false;
    }
    private void showInterrupted(){
        statusPanel.setVisibility(View.VISIBLE);stageText.setText("Previous installation interrupted");
        stageText.setTextColor(INK);resultText.setText(journalCorrupt?"Recovery information could not be read. Check your watch, then dismiss this check.":"Tap Check installation to see whether the requested version is already on your watch. No APK will be sent.");
        progress.setVisibility(View.GONE);cancelBtn.setVisibility(View.GONE);recoveryBtn.setVisibility(View.GONE);
    }
    private void offerAddress(){
        if(active!=null||!paired)return;
        recoveryBtn.setText("Enter watch address");recoveryBtn.setVisibility(View.VISIBLE);
        recoveryBtn.setOnClickListener(v->manualConnect(true));
    }
    private void offerRetry(){
        if(active!=null||!checkMissing||pending==null)return;
        recoveryBtn.setText("Retry installation…");recoveryBtn.setVisibility(View.VISIBLE);
        recoveryBtn.setOnClickListener(v->{
            PendingInstall record=pending;
            if(active!=null||record==null||!checkMissing||apk==null||!record.matchesFile(apk.getName(),packageName,versionCode))return;
            recoveryDialog=new AlertDialog.Builder(this).setTitle("Retry installation?").setMessage("Only retry if the watch has finished its previous attempt. The requested version was not found.")
                .setNegativeButton("Cancel",null).setPositiveButton("Retry",(d,w)->{clearRecovery();send();}).show();
            AlertDialog shown=recoveryDialog;shown.setOnDismissListener(d->{if(recoveryDialog==shown)recoveryDialog=null;});
        });
    }
    private void dismissRecovery(){
        if(active!=null||!hasRecovery())return;
        new AlertDialog.Builder(this).setTitle("Dismiss installation check?").setMessage("This only clears the interrupted attempt in WatchTransfer. It does not change anything on your watch. Check the watch before installing again.")
            .setNegativeButton("Cancel",null).setPositiveButton("Dismiss",(d,w)->{clearRecovery();statusPanel.setVisibility(View.GONE);refresh();}).show();
    }
    private boolean authenticationFailure(Exception e){
        if(e==null)return false;
        for(Throwable cause=e;cause!=null;cause=cause.getCause()){
            String name=cause.getClass().getSimpleName().toLowerCase(Locale.ROOT),message=Objects.toString(cause.getMessage(),"").toLowerCase(Locale.ROOT);
            if(name.contains("pairingrequired")||name.contains("authentication")||message.contains("unauthor")||message.contains("pairing required"))return true;
        }
        return false;
    }
    private String friendly(Exception e){
        if(e==null)return "Try again. Check the watch’s Wireless debugging screen.";
        if(authenticationFailure(e))
            return "The watch did not accept this connection. If WatchTransfer is still listed under Paired devices, try the current connection address first. Pair again only if the saved pairing no longer works.";
        if(e instanceof java.net.ConnectException||e instanceof java.net.SocketTimeoutException)
            return "Could not reach your watch. Keep Wireless debugging open and check both devices use the same private Wi-Fi. Your pairing is saved; try the current connection address.";
        String raw=e.getMessage();
        if(raw==null||raw.isBlank())return "Connection interrupted. Check Wi-Fi and wireless debugging, then retry.";
        // The user-facing part is authored by the app; omit raw package-manager output.
        int split=raw.indexOf("\nWatch response:");if(split>=0)raw=raw.substring(0,split);
        return raw.length()>400?raw.substring(0,400):raw;
    }
    private Operation begin(String title){
        Operation job=new Operation(SystemClock.elapsedRealtime());active=job;lastPercent=-2;lastStage="";
        refresh();statusPanel.setVisibility(View.VISIBLE);stageText.setTextColor(INK);stageText.setText(title);progress.setVisibility(View.VISIBLE);progress.setIndeterminate(true);resultText.setText("");
        recoveryBtn.setVisibility(View.GONE);cancelBtn.setText("Cancel");cancelBtn.setVisibility(View.VISIBLE);cancelBtn.setEnabled(true);cancelBtn.setOnClickListener(v->requestCancel(job,false));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);main.removeCallbacks(watchdog);main.postDelayed(watchdog,1000);
        return job;
    }
    private boolean current(Operation job){return !destroyed&&active==job;}
    private void updateStage(Operation job,String message,int percent){
        job.lastActivity=SystemClock.elapsedRealtime();
        if(job.cancelled())throw new CancellationException();
        if(job.postedPercent==percent&&job.postedStage.equals(message))return;
        job.postedPercent=percent;job.postedStage=message;
        main.post(()->{
            if(!current(job)||job.cancelled()||lastPercent==percent&&lastStage.equals(message))return;
            lastPercent=percent;lastStage=message;stageText.setText(percent<0?message:String.format(Locale.UK,"%s %d%%",message,percent));
            progress.setVisibility(View.VISIBLE);progress.setIndeterminate(percent<0);if(percent>=0)progress.setProgress(percent);
        });
    }
    private void requestCancel(Operation job,boolean stalled){
        if(!current(job)||!job.cancel())return;
        if(waitingForTarget){finishCancelled(job);return;}
        cancelledAt=SystemClock.elapsedRealtime();stageText.setText(stalled?"Connection stalled — stopping…":"Stopping…");resultText.setText(WatchFlow.cancelledMessage(job.installStarted()));
        progress.setIndeterminate(true);cancelBtn.setText("Stopping…");cancelBtn.setEnabled(false);
        interrupt(job);
        main.postDelayed(()->{if(current(job)&&job.cancelled())cancelBtn.setEnabled(true);},CANCEL_GRACE_MS);
    }
    private void interrupt(Operation job){
        Thread t=job.worker;if(t!=null)t.interrupt();
        WatchTransport c=transport;InputStream in=activeInput;
        if(c!=null||in!=null)new Thread(()->{try{if(in!=null)in.close();}catch(Exception ignored){}try{if(c!=null)c.disconnect();}catch(Exception ignored){}},"watchtransfer-cancel").start();
    }
    private void closeTransport(){WatchTransport c=transport;if(c!=null)try{c.close();}catch(Exception ignored){}finally{transport=null;}}
    private void finishCancelled(Operation job){finish(job,"Stopped",hasRecovery()?"Installation outcome still unknown. Use Check installation before retrying.":WatchFlow.cancelledMessage(job.installStarted()),false);}
    private void postFailure(Operation job,String title,String message){main.post(()->{if(current(job)){if(job.cancelled())finishCancelled(job);else finish(job,title,message,false);}});}
    private void finish(Operation job,String title,String message,boolean success){
        if(!current(job))return;
        active=null;waitingForTarget=false;++searchGeneration;main.removeCallbacks(watchdog);getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        stageText.setText(title);stageText.setTextColor(success?GREEN:RED);resultText.setText(message);progress.setVisibility(View.GONE);cancelBtn.setVisibility(View.GONE);recoveryBtn.setVisibility(View.GONE);refresh();
    }
    private void toast(String msg){Toast.makeText(this,msg,Toast.LENGTH_LONG).show();}
    private void help(){
        new AlertDialog.Builder(this).setTitle("Set up your Galaxy Watch7").setMessage("1. On your watch, open Settings → About watch → Software information. Tap Software version five times.\n2. In Settings → Developer options, turn on ADB debugging and Wireless debugging. Allow your trusted Wi-Fi.\n3. Open Pair new device and enter the six-digit code here.\n\nNext time, only turn on Wireless debugging. Pair again only if the watch forgets the pairing. If automatic discovery is unavailable, use More options → Enter connection address. Turn debugging off after installing.")
            .setPositiveButton("Got it",null).show();
    }
    private void forget(){
        if(active!=null)return;
        new AlertDialog.Builder(this).setTitle("Forget pairing?").setMessage("Removes WatchTransfer’s saved key. Reopen the app to pair again. Remove WatchTransfer from the watch's paired devices list to revoke access.")
            .setNegativeButton("Cancel",null).setPositiveButton("Forget",(d,w)->{
                File identity=new File(getNoBackupFilesDir(),"adb-identity.bin");
                if(identity.exists()&&!identity.delete()){toast("Could not remove saved key.");return;}
                prefs.edit().remove("service").remove("model").remove("serial").remove("host").remove("first").remove("paired").remove("port").remove("verifiedFile").commit();restartApp();
            }).show();
    }
    private void restartApp(){finishAndRemoveTask();android.os.Process.killProcess(android.os.Process.myPid());}
    // Package-private dependency substitution; not reachable from intents or UI.
    void setTransportFactoryForTest(WatchTransport.Factory f){factory=f;testTransport=true;discovery.stop();}
    AlertDialog pairingDialogForTest(){return pairDialog;}
    AlertDialog manualDialogForTest(){return manualDialog;}
    AlertDialog retryDialogForTest(){return recoveryDialog;}
    void setSearchWaitForTest(long ms){searchWaitMs=ms;}
}
