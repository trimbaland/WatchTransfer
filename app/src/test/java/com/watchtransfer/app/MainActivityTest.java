package com.watchtransfer.app;
import android.app.*;
import android.content.*;
import android.view.View;
import android.widget.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowAlertDialog;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=34)
@LooperMode(LooperMode.Mode.PAUSED)
public class MainActivityTest {
    private ActivityController<MainActivity> controller;
    private MainActivity activity;
    private android.content.Context context;
    private android.content.SharedPreferences prefs;
    private FakeTransport fake;
    @Before public void setup() throws Exception{
        context=org.robolectric.RuntimeEnvironment.getApplication();
        prefs=context.getSharedPreferences("watch",Context.MODE_PRIVATE);prefs.edit().clear().commit();
        new File(context.getNoBackupFilesDir(),"adb-identity.bin").delete();
    }
    @After public void teardown(){if(controller!=null)controller.destroy();}
    private void launch(){
        controller=Robolectric.buildActivity(MainActivity.class).create();
        activity=controller.get();fake=new FakeTransport();
        activity.setTransportFactoryForTest(()->fake);
    }
    private void seedPairing()throws Exception{
        new File(context.getNoBackupFilesDir(),"adb-identity.bin").createNewFile();
        prefs.edit().putBoolean("paired",true).putString("service","saved").putString("host","192.168.1.8").putString("model","Samsung SM-L310").putString("serial","SERIAL").commit();
    }
    private void seedApk()throws Exception{
        File f=new File(context.getCacheDir(),"watchtransfer-qa.apk");try(var out=new FileOutputStream(f)){out.write(1);}
        prefs.edit().putString("apkFile",f.getName()).putString("apkPackage","com.example.watch").putString("apkLabel","QA Watch").putString("apkVersion","v2").putLong("apkVersionCode",2).commit();
    }
    private Discovery.Device device(String type,String name,int port){return new Discovery.Device(name,type,new TransferCore.Endpoint("192.168.1.8",port));}
    private TextView view(String tag){return activity.getWindow().getDecorView().findViewWithTag(tag);}
    private String label(String tag){return view(tag).getText().toString();}
    private void click(String tag){view(tag).performClick();}
    private void awaitText(String tag,String text)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(System.nanoTime()<until){
            shadowOf(android.os.Looper.getMainLooper()).idle();
            if(label(tag).equals(text))return;
            Thread.sleep(15);
        }
        fail("Expected "+tag+" = "+text+"; actual "+label(tag));
    }
    @Test public void freshLaunchOneMainActionAndPairingDialog(){
        launch();assertEquals("Pair my watch",label("primary"));
        assertEquals("One-time setup required.",label("watch-status"));
        click("primary");AlertDialog d=ShadowAlertDialog.getLatestAlertDialog();assertNotNull(d);
        EditText pin=d.getWindow().getDecorView().findViewWithTag("pair-code");assertNotNull(pin);
        pin.setText("123");d.getButton(-1).performClick();assertNotNull(pin.getError());assertEquals(0,fake.pairs);
    }
    @Test public void pairedButNoFilePromptsChooseAndDoesNotDuplicate()throws Exception{
        seedPairing();launch();
        assertEquals("Choose APK",label("primary"));assertEquals(View.GONE,view("choose-apk").getVisibility());
    }
    @Test public void returningFlowDiscoversAndInstallsWithOneTap()throws Exception{
        seedPairing();seedApk();launch();assertEquals("Find my watch",label("primary"));
        activity.updateDevices(List.of(device(Discovery.CONNECT,"saved",45678)));
        assertEquals("Install on watch",label("primary"));
        click("primary");awaitText("stage","Installed on your watch");
        assertEquals(1,fake.installs);assertEquals(45678,fake.port);assertEquals(2,fake.versionCode);assertEquals("com.example.watch",fake.pkg);
        assertTrue(prefs.getString("last","").contains("QA Watch v2"));
    }
    @Test public void wrongWatchStopsBeforeAnyApkIsSent()throws Exception{
        seedPairing();seedApk();launch();fake.identity=new WatchTransport.Identity("Samsung SM-L310","DIFFERENT");
        activity.updateDevices(List.of(device(Discovery.CONNECT,"saved",50001)));click("primary");awaitText("stage","Could not install");
        assertEquals(0,fake.installs);assertFalse(prefs.contains("last"));
    }
    @Test public void installFailureNeverClaimsSuccess()throws Exception{
        seedPairing();seedApk();launch();fake.failInstall=true;
        activity.updateDevices(List.of(device(Discovery.CONNECT,"saved",50001)));click("primary");awaitText("stage","Installation not confirmed");
        assertFalse(prefs.contains("last"));assertTrue(label("result").contains("different key"));
    }
    @Test public void pairAddressArrivesLateAndConnectPortAppearsLater()throws Exception{
        seedApk();launch();click("primary");AlertDialog d=ShadowAlertDialog.getLatestAlertDialog();
        activity.updateDevices(List.of(device(Discovery.PAIR,"pair",40000)));
        EditText code=d.getWindow().getDecorView().findViewWithTag("pair-code");
        code.setText("012345");d.getButton(-1).performClick();awaitText("stage","Paired");
        assertEquals(1,fake.pairs);assertEquals(40000,fake.port);
        assertEquals("Find my watch",label("primary"));
        activity.updateDevices(List.of(device(Discovery.CONNECT,"new",41111)));
        assertEquals("Install on watch",label("primary"));
    }
    @Test public void cancellationDuringInstallNeverWritesSuccess()throws Exception{
        seedPairing();seedApk();launch();fake.blockInstall=true;
        activity.updateDevices(List.of(device(Discovery.CONNECT,"saved",50001)));click("primary");
        assertTrue(fake.enteredInstall.await(5,TimeUnit.SECONDS));
        click("cancel");awaitText("stage","Stopped");
        assertTrue(label("result").contains("may have started"));assertFalse(prefs.contains("last"));
    }
    @Test public void missingIdentityDoesNotPretendPaired()throws Exception{
        seedApk();prefs.edit().putBoolean("paired",true).commit();launch();assertEquals("Pair my watch",label("primary"));
    }
    private static final class FakeTransport implements WatchTransport {
        volatile int pairs,installs,port;volatile long versionCode;volatile String pkg;volatile boolean failInstall,blockInstall;
        final CountDownLatch enteredInstall=new CountDownLatch(1);
        Identity identity=new Identity("Samsung SM-L310","SERIAL");
        public boolean pair(String host,int port,String code){pairs++;this.port=port;return true;}
        public boolean connect(String host,int port){this.port=port;return true;}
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
