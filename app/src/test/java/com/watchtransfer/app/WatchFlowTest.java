package com.watchtransfer.app;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;

public class WatchFlowTest {
    static WatchFlow.Candidate c(String name,String ip,int port){return new WatchFlow.Candidate(name,new TransferCore.Endpoint(ip,port));}
    @Test public void completeActionMatrix(){
        for(int mask=0;mask<16;mask++){
            boolean busy=(mask&1)!=0,paired=(mask&2)!=0,apk=(mask&4)!=0,ready=(mask&8)!=0;
            WatchFlow.Action expected=busy?WatchFlow.Action.BUSY:!paired?WatchFlow.Action.PAIR:!apk?WatchFlow.Action.CHOOSE:ready?WatchFlow.Action.NEXT:WatchFlow.Action.INSTALL;
            assertEquals(expected,WatchFlow.next(busy,paired,apk,ready));
        }
    }
    @Test public void unresolvedInstallTakesPriorityOverFileAndPreviousSuccess(){
        assertEquals(WatchFlow.Action.CHECK,WatchFlow.next(false,true,false,false,true));
        assertEquals(WatchFlow.Action.CHECK,WatchFlow.next(false,true,true,true,true));
        assertEquals(WatchFlow.Action.PAIR,WatchFlow.next(false,false,true,false,true));
        assertEquals(WatchFlow.Action.BUSY,WatchFlow.next(true,true,true,false,true));
    }
    @Test public void discoveryArrivingAfterPairingWorks(){
        var watch=c("watch","192.168.1.8",43210);
        assertNull(WatchFlow.select(List.of(),null,"","192.168.1.8",true));
        assertEquals(watch,WatchFlow.select(List.of(watch),null,"","192.168.1.8",true));
    }
    @Test public void rememberedServiceUsesNewPortAndIp(){
        var old=c("watch","192.168.1.8",43210);var updated=c("watch","192.168.1.9",55666);
        assertEquals(updated,WatchFlow.select(List.of(updated),null,old.service(),old.endpoint().host(),false));
    }
    @Test public void newServiceOnlyUsesHostIfPermitted(){
        var watch=c("new-watch","192.168.1.8",34000);
        assertNull(WatchFlow.select(List.of(watch),null,"old-watch","192.168.1.8",false));
        assertEquals(watch,WatchFlow.select(List.of(watch),null,"old-watch","192.168.1.8",true));
    }
    @Test public void noUnknownDeviceOrAmbiguousHost(){
        var a=c("a","192.168.1.8",1111);var b=c("b","192.168.1.8",2222);
        assertNull(WatchFlow.select(List.of(a,b),null,"","192.168.1.8",true));
        assertNull(WatchFlow.select(List.of(a),null,"","192.168.1.10",true));
        assertNull(WatchFlow.select(List.of(a),null,"","",true));
    }
    @Test public void exactRememberedServiceWinsOverSameHost(){
        var a=c("new","192.168.1.8",1111);var b=c("saved","192.168.1.8",2222);
        assertEquals(b,WatchFlow.select(List.of(a,b),null,"saved","192.168.1.8",true));
    }
    @Test public void manualAddressWinsButExplicitDiscoveredTargetRefreshes(){
        var manual=c("","192.168.1.8",1111);var b=c("saved","192.168.1.9",2222);
        assertEquals(manual,WatchFlow.select(List.of(b),manual,"saved","192.168.1.9",true));
        var newB=c("saved","192.168.1.9",3333);
        assertEquals(newB,WatchFlow.select(List.of(newB),b,"other","",false));
        assertNull(WatchFlow.select(List.of(),b,"other","",false));
    }
    @Test public void identityVerificationBeforeTransfer(){
        assertTrue(WatchFlow.identityMatches("Samsung SM-L310","ABC123","Samsung SM-L310","ABC123"));
        assertFalse(WatchFlow.identityMatches("Samsung SM-L310","ABC123","Samsung SM-L310","XYZ789"));
        assertFalse(WatchFlow.identityMatches("Samsung SM-L310","ABC123","Samsung SM-L310",""));
        assertFalse(WatchFlow.identityMatches("Samsung SM-L310","","other",""));
        assertFalse(WatchFlow.identityMatches("","","",""));
        assertTrue(WatchFlow.identityMatches("","","Samsung SM-L310","ABC123"));
    }
    @Test public void cancellationRaceAndUncertainInstall()throws Exception{
        Operation early=new Operation(0);
        assertTrue(early.cancel());assertFalse(early.cancel());
        assertThrows(java.io.InterruptedIOException.class,early::startInstall);
        assertFalse(early.installStarted());assertTrue(WatchFlow.cancelledMessage(false).contains("No installation"));
        Operation late=new Operation(0);late.startInstall();late.cancel();
        assertTrue(late.installStarted());assertTrue(WatchFlow.cancelledMessage(true).contains("may have started"));
        assertThrows(java.io.InterruptedIOException.class,late::check);
    }
    @Test public void cachedAddressOnlyAfterVerifiedSerial(){
        assertNull(WatchFlow.savedEndpoint("192.168.1.8",1111,"saved",""));
        assertNull(WatchFlow.savedEndpoint("8.8.8.8",1111,"saved","SERIAL"));
        assertNull(WatchFlow.savedEndpoint("192.168.1.8",0,"saved","SERIAL"));
        assertEquals(c("saved","192.168.1.8",1111),WatchFlow.savedEndpoint("192.168.1.8",1111,"saved","SERIAL"));
    }
    @Test public void retryOnlyBoundedPreTransferConnectionFailures(){
        var network=new java.net.ConnectException("Connection refused");
        assertTrue(WatchFlow.reconnectAllowed(1,true,false,false,network));
        assertTrue(WatchFlow.reconnectAllowed(1,true,false,false,new java.net.SocketTimeoutException()));
        assertTrue(WatchFlow.reconnectAllowed(2,true,false,false,network));
        assertFalse(WatchFlow.reconnectAllowed(3,true,false,false,network));
        assertFalse(WatchFlow.reconnectAllowed(1,false,false,false,network));
        assertFalse(WatchFlow.reconnectAllowed(1,true,true,false,network));
        assertFalse(WatchFlow.reconnectAllowed(1,true,false,true,network));
        assertFalse(WatchFlow.reconnectAllowed(1,true,false,false,new java.io.IOException("Unauthorized")));
        assertFalse(WatchFlow.reconnectAllowed(1,true,false,false,new javax.net.ssl.SSLException("Handshake failed")));
        assertFalse(WatchFlow.reconnectAllowed(1,true,false,false,new java.io.InterruptedIOException("Cancelled")));
        assertFalse(WatchFlow.reconnectAllowed(1,true,false,false,new IllegalStateException("Unexpected library state")));
    }
    @Test public void serialServiceRecognizesChangedNameIpAndPort(){
        var changed=c("adb-SERIAL-xyz","192.168.9.4",49222);
        var unrelated=c("adb-SERIAL2-xyz","192.168.9.5",49223);
        assertEquals(changed,WatchFlow.select(List.of(changed,unrelated),null,"adb-SERIAL-old","192.168.1.8",true,"SERIAL"));
        assertNull(WatchFlow.select(List.of(unrelated),null,"old","192.168.1.8",true,"SERIAL"));
        assertNull(WatchFlow.select(List.of(changed,c("adb-SERIAL-other","192.168.9.6",49225)),null,"old","192.168.1.8",true,"SERIAL"));
    }
    @Test public void freshEndpointWinsBeforeSameEndpointRetry(){
        var stale=c("saved","192.168.1.8",40001);var fresh=c("adb-SERIAL-new","192.168.1.9",50001);
        var attempted=Map.of(stale.endpoint(),1);
        assertEquals(fresh,WatchFlow.freshCandidate(List.of(stale,fresh),null,"saved","192.168.1.8",true,"SERIAL",attempted,false));
        assertNull(WatchFlow.freshCandidate(List.of(stale),null,"saved","192.168.1.8",true,"SERIAL",attempted,false));
        assertEquals(stale,WatchFlow.freshCandidate(List.of(stale),null,"saved","192.168.1.8",true,"SERIAL",attempted,true));
        assertNull(WatchFlow.freshCandidate(List.of(stale),null,"saved","192.168.1.8",true,"SERIAL",Map.of(stale.endpoint(),2),true));
    }
    @Test public void manualAddressCannotSwitchToAnotherWatchOnRetry(){
        var explicit=c("","192.168.1.8",40001);var fresh=c("saved","192.168.1.9",50001);
        assertNull(WatchFlow.freshCandidate(List.of(fresh),explicit,"saved","192.168.1.9",true,"SERIAL",Map.of(explicit.endpoint(),1),false));
        assertEquals(explicit,WatchFlow.freshCandidate(List.of(fresh),explicit,"saved","192.168.1.9",true,"SERIAL",Map.of(explicit.endpoint(),1),true));
        assertFalse(WatchFlow.reconnectAllowed(1,true,false,false,new WatchTransport.IdentityRejected("wrong watch")));
    }
    @Test public void packageAndExactVersionAreRequired(){
        assertTrue(TransferCore.versionVerified("package:com.test.app versionCode:123\n","com.test.app",123));
        assertFalse(TransferCore.versionVerified("package:com.test.app2 versionCode:123","com.test.app",123));
        assertFalse(TransferCore.versionVerified("package:com.test.app versionCode:12","com.test.app",123));
        assertFalse(TransferCore.versionVerified("package:com.test.app versionCode:123\n[Watch exit status 1]","com.test.app",123));
        assertFalse(TransferCore.versionVerified("package:com.test.app versionCode:1234","com.test.app",123));
        assertTrue(TransferCore.versionVerified("package:com.other.app versionCode:1\r\npackage:com.test.app versionCode:4294967297\r\n","com.test.app",4294967297L));
    }
}
