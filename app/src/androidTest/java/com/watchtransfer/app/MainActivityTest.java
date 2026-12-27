package com.watchtransfer.app;

import android.app.AlertDialog;
import android.content.*;
import android.view.View;
import android.widget.*;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class MainActivityTest {
    private ActivityScenario<MainActivity> scenario;
    private Context context;
    private SharedPreferences prefs;
    private FakeTransport fake;
    @Before public void setup()throws Exception{
        context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        prefs=context.getSharedPreferences("watch",Context.MODE_PRIVATE);prefs.edit().clear().commit();
        new File(context.getNoBackupFilesDir(),"adb-identity.bin").delete();
    }
    @After public void teardown(){if(scenario!=null)scenario.close();}
    private void launch(){
        fake=new FakeTransport();scenario=ActivityScenario.launch(MainActivity.class);
        scenario.onActivity(a->a.setTransportFactoryForTest(()->fake));
    }
    private void seedPairing()throws Exception{
        new File(context.getNoBackupFilesDir(),"adb-identity.bin").createNewFile();
        prefs.edit().putBoolean("paired",true).putString("service","saved").putString("host","192.168.1.8").putString("model","Samsung SM-L310").putString("serial","SERIAL").commit();
    }
    private void seedApk()throws Exception{
        File file=new File(context.getCacheDir(),"watchtransfer-qa.apk");
        try(var out=new FileOutputStream(file)){out.write(1);}
        prefs.edit().putString("apkFile",file.getName()).putString("apkPackage","com.example.watch").putString("apkLabel","QA Watch").putString("apkVersion","v2").putLong("apkVersionCode",2).commit();
    }
    private Discovery.Device device(String type,String name,int port){return new Discovery.Device(name,type,new TransferCore.Endpoint("192.168.1.8",port));}
    private void devices(Discovery.Device... devices){scenario.onActivity(a->a.updateDevices(List.of(devices)));}
    private TextView view(MainActivity a,String tag){return a.getWindow().getDecorView().findViewWithTag(tag);}
    private <T>T read(Function<MainActivity,T> f){AtomicReference<T> result=new AtomicReference<>();scenario.onActivity(a->result.set(f.apply(a)));return result.get();}
    private String label(String tag){return read(a->view(a,tag).getText().toString());}
    private void click(String tag){scenario.onActivity(a->view(a,tag).performClick());}
    private void awaitText(String tag,String text)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(System.nanoTime()<until){
            if(label(tag).equals(text))return;
            Thread.sleep(30);
        }
        fail("Expected "+tag+" = "+text+"; actual "+label(tag));
    }
    @Test public void freshLaunchOneMainActionAndPairingDialog(){
        launch();assertEquals("Pair my watch",label("primary"));assertEquals("One-time setup required.",label("watch-status"));
        click("primary");
        scenario.onActivity(a->{
            AlertDialog d=a.pairingDialogForTest();assertNotNull(d);
            EditText pin=d.getWindow().getDecorView().findViewWithTag("pair-code");assertNotNull(pin);
            pin.setText("123");d.getButton(-1).performClick();assertNotNull(pin.getError());
        });assertEquals(0,fake.pairs);
    }
    @Test public void pairedButNoFilePromptsChooseAndDoesNotDuplicate()throws Exception{
        seedPairing();launch();assertEquals("Choose APK",label("primary"));
        assertEquals((Integer)View.GONE,read(a->view(a,"choose-apk").getVisibility()));
    }
    @Test public void returningFlowDiscoversAndInstallsWithOneTap()throws Exception{
        seedPairing();seedApk();launch();assertEquals("Install on watch",label("primary"));
        devices(device(Discovery.CONNECT,"saved",45678));assertEquals("Install on watch",label("primary"));
        click("primary");awaitText("stage","Installed on your watch");
        assertEquals(1,fake.installs);assertEquals(45678,fake.port);assertEquals(2,fake.versionCode);assertEquals("com.example.watch",fake.pkg);
        assertTrue(prefs.getString("last","").contains("QA Watch v2"));
        assertEquals("Choose another APK",label("primary"));
        assertEquals("watchtransfer-qa.apk",prefs.getString("verifiedFile",""));
    }
    @Test public void wrongWatchStopsBeforeAnyApkIsSent()throws Exception{
        seedPairing();seedApk();launch();fake.identity=new WatchTransport.Identity("Samsung SM-L310","DIFFERENT");
        devices(device(Discovery.CONNECT,"saved",50001));click("primary");awaitText("stage","Could not install");
        assertEquals(0,fake.installs);assertFalse(prefs.contains("last"));
    }
    @Test public void installFailureNeverClaimsSuccess()throws Exception{
        seedPairing();seedApk();launch();fake.failInstall=true;
        devices(device(Discovery.CONNECT,"saved",50001));click("primary");awaitText("stage","Installation not confirmed");
        assertFalse(prefs.contains("last"));assertTrue(label("result").contains("different key"));
    }
    @Test public void pairAddressArrivesLateAndConnectPortAppearsLater()throws Exception{
        seedApk();launch();click("primary");devices(device(Discovery.PAIR,"pair",40000));
        scenario.onActivity(a->{
            AlertDialog d=a.pairingDialogForTest();assertNotNull(d);
            EditText code=d.getWindow().getDecorView().findViewWithTag("pair-code");code.setText("012345");d.getButton(-1).performClick();
        });
        awaitText("stage","Paired");assertEquals(1,fake.pairs);assertEquals(40000,fake.port);assertEquals("Install on watch",label("primary"));
        devices(device(Discovery.CONNECT,"new",41111));assertEquals("Install on watch",label("primary"));
    }
    @Test public void cancellationDuringInstallNeverWritesSuccess()throws Exception{
        seedPairing();seedApk();launch();fake.blockInstall=true;
        devices(device(Discovery.CONNECT,"saved",50001));click("primary");
        assertTrue(fake.enteredInstall.await(5,TimeUnit.SECONDS));click("cancel");awaitText("stage","Stopped");
        assertTrue(label("result").contains("may have started"));assertFalse(prefs.contains("last"));
    }
    @Test public void missingIdentityDoesNotPretendPaired()throws Exception{
        seedApk();prefs.edit().putBoolean("paired",true).commit();launch();assertEquals("Pair my watch",label("primary"));
    }
    @Test public void sharedSignedApkImportsAndBadReplacementPreservesIt()throws Exception{
        launch();
        shareFixture("/apk");awaitText("stage","APK ready");
        String title=label("apk-title");assertNotEquals("No APK selected",title);
        assertEquals("com.watchtransfer.app.test",prefs.getString("apkPackage",""));
        shareFixture("/bad");awaitText("stage","Could not open APK");
        assertEquals(title,label("apk-title"));assertEquals("com.watchtransfer.app.test",prefs.getString("apkPackage",""));
    }
    @Test public void cachedApkDisappearingDoesNotClaimReady()throws Exception{
        seedPairing();seedApk();new File(context.getCacheDir(),"watchtransfer-qa.apk").delete();
        launch();assertEquals("Choose APK",label("primary"));assertEquals("No APK selected",label("apk-title"));
    }
    @Test public void oneTapWaitsForLateDiscoveryThenInstalls()throws Exception{
        seedPairing();seedApk();launch();click("primary");
        awaitText("stage","Finding your watch…");
        devices(device(Discovery.CONNECT,"unrelated",10001),device(Discovery.CONNECT,"other",10002));
        assertEquals(0,fake.connects);
        devices(device(Discovery.CONNECT,"saved",50123));awaitText("stage","Installed on your watch");
        assertEquals(1,fake.connects);assertEquals(1,fake.installs);assertEquals(50123,fake.port);
    }
    @Test public void cancelSearchPreventsLateAutomaticInstall()throws Exception{
        seedPairing();seedApk();launch();click("primary");awaitText("stage","Finding your watch…");
        click("cancel");awaitText("stage","Stopped");
        devices(device(Discovery.CONNECT,"saved",50123));
        assertEquals(0,fake.connects);assertEquals("Install on watch",label("primary"));
    }
    @Test public void discoveryTimeoutPreservesSelectionAndRequiresNewTap()throws Exception{
        seedPairing();seedApk();launch();scenario.onActivity(a->a.setSearchWaitForTest(350));
        click("primary");awaitText("stage","Watch not found");
        assertTrue(label("result").contains("pairing are saved"));assertEquals("QA Watch",label("apk-title"));
        devices(device(Discovery.CONNECT,"saved",50123));assertEquals(0,fake.connects);
        click("primary");awaitText("stage","Installed on your watch");assertEquals(1,fake.installs);
    }
    @Test public void failedConnectionRediscoversPortAndRetriesOnce()throws Exception{
        seedPairing();seedApk();launch();fake.connectFailures=1;
        devices(device(Discovery.CONNECT,"saved",40001));click("primary");awaitText("stage","Reconnecting to watch…");
        devices(device(Discovery.CONNECT,"saved",50001));awaitText("stage","Installed on your watch");
        assertEquals(2,fake.connects);assertEquals(50001,fake.port);assertEquals(1,fake.installs);
    }
    @Test public void repeatedConnectionFailureStopsWithoutInstall()throws Exception{
        seedPairing();seedApk();launch();fake.connectFailures=2;
        devices(device(Discovery.CONNECT,"saved",40001));click("primary");awaitText("stage","Reconnecting to watch…");
        devices(device(Discovery.CONNECT,"saved",50001));awaitText("stage","Could not install");
        assertEquals(2,fake.connects);assertEquals(0,fake.installs);assertFalse(prefs.contains("last"));
    }
    @Test public void authenticationFailureDoesNotLoopOrErasePairing()throws Exception{
        seedPairing();seedApk();launch();fake.authFail=true;
        devices(device(Discovery.CONNECT,"saved",40001));click("primary");awaitText("stage","Could not install");
        assertEquals(1,fake.connects);assertEquals(0,fake.installs);assertTrue(prefs.getBoolean("paired",false));
    }
    @Test public void cachedAddressWorksIfDiscoveryUnavailable()throws Exception{
        seedPairing();seedApk();prefs.edit().putInt("port",49111).commit();launch();click("primary");
        awaitText("stage","Installed on your watch");assertEquals(1,fake.connects);assertEquals(49111,fake.port);
    }
    @Test public void cachedAddressChecksIdentityBeforeInstall()throws Exception{
        seedPairing();seedApk();prefs.edit().putInt("port",49111).commit();launch();
        fake.identity=new WatchTransport.Identity("Samsung SM-L310","DIFFERENT");click("primary");
        awaitText("stage","Could not install");assertEquals(1,fake.connects);assertEquals(0,fake.installs);
    }
    @Test public void pairCodeCanBeSubmittedBeforeAddressArrives()throws Exception{
        launch();click("primary");scenario.onActivity(a->{
            AlertDialog d=a.pairingDialogForTest();
            EditText code=d.getWindow().getDecorView().findViewWithTag("pair-code");code.setText("012345");d.getButton(-1).performClick();
            assertFalse(d.getButton(-1).isEnabled());
        });
        assertEquals(0,fake.pairs);
        devices(device(Discovery.PAIR,"pair",40001));awaitText("stage","Paired");assertEquals(1,fake.pairs);
    }
    @Test public void ambiguousPairAddressesRequireManualConfirmation()throws Exception{
        launch();click("primary");scenario.onActivity(a->{
            AlertDialog d=a.pairingDialogForTest();
            EditText code=d.getWindow().getDecorView().findViewWithTag("pair-code");code.setText("012345");d.getButton(-1).performClick();
        });
        devices(device(Discovery.PAIR,"one",40001),device(Discovery.PAIR,"two",40002));
        assertEquals(0,fake.pairs);
        scenario.onActivity(a->{AlertDialog d=a.pairingDialogForTest();assertNotNull(d);assertTrue(d.getButton(-1).isEnabled());});
    }
    @Test public void verifiedFileOffersNextApkAfterReopen()throws Exception{
        seedPairing();seedApk();prefs.edit().putString("verifiedFile","watchtransfer-qa.apk").commit();launch();
        assertEquals("Choose another APK",label("primary"));
        devices(device(Discovery.CONNECT,"saved",50001));assertEquals("Choose another APK",label("primary"));
        assertEquals(0,fake.installs);
    }
    private void shareFixture(String path){
        scenario.onActivity(a->{
            // Inject the share through the production handler, keeping ActivityScenario's
            // launch intent intact so its lifecycle monitor can close the activity.
            Intent launch=a.getIntent();
            try{a.onNewIntent(new Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive")
                .putExtra(Intent.EXTRA_STREAM,android.net.Uri.parse("content://com.watchtransfer.app.test.fixture"+path)));}
            finally{a.setIntent(launch);}
        });
    }
    private static final class FakeTransport implements WatchTransport{
        volatile int pairs,installs,port,connects,connectFailures;volatile long versionCode;volatile String pkg;volatile boolean failInstall,blockInstall,authFail;
        final CountDownLatch enteredInstall=new CountDownLatch(1);
        Identity identity=new Identity("Samsung SM-L310","SERIAL");
        public boolean pair(String host,int port,String code){pairs++;this.port=port;return true;}
        public boolean connect(String host,int port)throws IOException{connects++;this.port=port;if(authFail)throw new IOException("Unauthorized");if(connectFailures>0){connectFailures--;throw new java.net.ConnectException("Connection refused");}return true;}
        public boolean isConnected(){return true;}
        public Identity identify(){return identity;}
        public void install(File apk,String pkg,long vc,Operation job,Listener listener)throws Exception{
            installs++;this.pkg=pkg;versionCode=vc;job.startInstall();enteredInstall.countDown();listener.stage("Installing on watch…",-1);
            if(blockInstall)Thread.sleep(10000);
            if(failInstall)throw new IOException("This version was signed with a different key.");
            job.check();
        }
        public void disconnect(){}public void close(){}
    }
}
