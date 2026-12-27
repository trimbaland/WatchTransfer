package com.watchtransfer.app;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;

public class Smoke {
    private static int checks=0;
    private static void check(boolean v){checks++;if(!v)throw new AssertionError("Check "+checks);}
    private static void throwsIO(Throwing r)throws Exception {boolean fail=false;try{r.run();}catch(IOException e){fail=true;}check(fail);}
    interface Throwing {void run()throws Exception;}
    public static void main(String[] args)throws Exception{
        check(TransferCore.Endpoint.parse("192.168.1.88:43111").port()==43111);
        check(TransferCore.validCode("012345"));check(!TransferCore.validCode("1234567"));
        for(String ip:List.of("127.0.0.1","8.8.8.8","192.168.1.999","01.2.3.4","::1"))check(!TransferCore.isLocalIpv4(ip));
        check(TransferCore.installSucceeded("Success\n"));check(!TransferCore.installSucceeded("6.7%"));check(!TransferCore.installSucceeded("Success\nFailure"));
        check(TransferCore.explain("INSTALL_FAILED_UPDATE_INCOMPATIBLE").contains("different key"));
        byte[] bytes=new byte[131073];new Random(24).nextBytes(bytes);
        ByteArrayOutputStream ack=new ByteArrayOutputStream();TransferCore.writeHeader(ack,"OKAY",0);
        ByteArrayOutputStream wire=new ByteArrayOutputStream();List<Long> progress=new ArrayList<>();
        String path="/data/local/tmp/watchtransfer-a1.apk";
        TransferCore.push(new ByteArrayInputStream(bytes),bytes.length,new ByteArrayInputStream(ack.toByteArray()),wire,path,(n,t)->progress.add(n));
        ByteArrayInputStream in=new ByteArrayInputStream(wire.toByteArray());
        check(new String(TransferCore.readExact(in,4),StandardCharsets.US_ASCII).equals("SEND"));
        check(new String(TransferCore.readExact(in,TransferCore.readInt(in)),StandardCharsets.US_ASCII).equals(path+",33200"));
        ByteArrayOutputStream decoded=new ByteArrayOutputStream();
        for(int i=0;i<3;i++){check(new String(TransferCore.readExact(in,4),StandardCharsets.US_ASCII).equals("DATA"));int n=TransferCore.readInt(in);check(n<=65536);decoded.write(TransferCore.readExact(in,n));}
        check(Arrays.equals(bytes,decoded.toByteArray()));check(progress.equals(List.of(65536L,131072L,131073L)));
        check(new String(TransferCore.readExact(in,4),StandardCharsets.US_ASCII).equals("DONE"));TransferCore.readInt(in);check(in.available()==0);
        throwsIO(()->TransferCore.push(new ByteArrayInputStream(bytes),bytes.length+1,new ByteArrayInputStream(ack.toByteArray()),new ByteArrayOutputStream(),path,(n,t)->{}));
        throwsIO(()->TransferCore.push(new ByteArrayInputStream(bytes),bytes.length,new ByteArrayInputStream(new byte[0]),new ByteArrayOutputStream(),path,(n,t)->{}));
        throwsIO(()->TransferCore.push(new ByteArrayInputStream(bytes),bytes.length,new ByteArrayInputStream(ack.toByteArray()),new ByteArrayOutputStream(),path,(n,t)->{throw new InterruptedIOException();}));
        throwsIO(()->TransferCore.push(new ByteArrayInputStream(bytes),bytes.length,new ByteArrayInputStream(ack.toByteArray()),new ByteArrayOutputStream(),"/bad;",(n,t)->{}));
        ByteArrayOutputStream rejected=new ByteArrayOutputStream();TransferCore.writeHeader(rejected,"FAIL",8);rejected.write("no space".getBytes(StandardCharsets.US_ASCII));
        throwsIO(()->TransferCore.push(new ByteArrayInputStream(bytes),bytes.length,new ByteArrayInputStream(rejected.toByteArray()),new ByteArrayOutputStream(),path,(n,t)->{}));
        check(TransferCore.readShell(new ByteArrayInputStream("Success\nWATCHTRANSFER_ab:0\n".getBytes(StandardCharsets.UTF_8)),"WATCHTRANSFER_ab").equals("Success"));
        check(!TransferCore.installSucceeded(TransferCore.readShell(new ByteArrayInputStream("Success\nWATCHTRANSFER_ab:1\n".getBytes(StandardCharsets.UTF_8)),"WATCHTRANSFER_ab")));
        throwsIO(()->TransferCore.readShell(new ByteArrayInputStream("Success\n".getBytes(StandardCharsets.UTF_8)),"WATCHTRANSFER_ab"));
        var generator=java.security.KeyPairGenerator.getInstance("RSA");generator.initialize(2048);var pair=generator.generateKeyPair();
        var retained=new RetainedRsaKey((java.security.interfaces.RSAPrivateCrtKey)pair.getPrivate());
        retained.destroy();check(!retained.isDestroyed());
        var signature=java.security.Signature.getInstance("SHA256withRSA");signature.initSign(retained);signature.update(bytes);byte[] signed=signature.sign();
        signature.initVerify(pair.getPublic());signature.update(bytes);check(signature.verify(signed));
        // Exhaustive action matrix and discovery/reconnect permutations.
        for(int mask=0;mask<16;mask++){
            boolean busy=(mask&1)!=0,paired=(mask&2)!=0,apk=(mask&4)!=0,ready=(mask&8)!=0;
            var expected=busy?WatchFlow.Action.BUSY:!paired?WatchFlow.Action.PAIR:!apk?WatchFlow.Action.CHOOSE:ready?WatchFlow.Action.NEXT:WatchFlow.Action.INSTALL;
            check(WatchFlow.next(busy,paired,apk,ready)==expected);
        }
        var old=new WatchFlow.Candidate("watch",new TransferCore.Endpoint("192.168.1.8",4000));
        var changed=new WatchFlow.Candidate("watch",new TransferCore.Endpoint("192.168.1.9",5000));
        var unknown=new WatchFlow.Candidate("unknown",new TransferCore.Endpoint("192.168.1.8",6000));
        var ambiguous=new WatchFlow.Candidate("other",new TransferCore.Endpoint("192.168.1.8",7000));
        check(WatchFlow.select(List.of(changed),null,"watch","192.168.1.8",false).equals(changed));
        check(WatchFlow.select(List.of(unknown),null,"watch","192.168.1.8",false)==null);
        check(WatchFlow.select(List.of(unknown),null,"watch","192.168.1.8",true).equals(unknown));
        check(WatchFlow.select(List.of(unknown,ambiguous),null,"","192.168.1.8",true)==null);
        check(WatchFlow.select(List.of(unknown,changed),old,"other","",false).equals(changed));
        check(WatchFlow.select(List.of(unknown),old,"other","",false)==null);
        check(WatchFlow.identityMatches("Samsung","serial","Samsung","serial"));
        check(!WatchFlow.identityMatches("Samsung","serial","Samsung","other"));
        check(!WatchFlow.identityMatches("Samsung","serial","Samsung",""));
        check(TransferCore.versionVerified("package:com.example.app versionCode:42","com.example.app",42));
        check(!TransferCore.versionVerified("package:com.example.app2 versionCode:42","com.example.app",42));
        check(!TransferCore.versionVerified("package:com.example.app versionCode:41","com.example.app",42));
        check(!TransferCore.versionVerified("package:com.example.app versionCode:42\n[Watch exit status 1]","com.example.app",42));
        Operation cancelled=new Operation(0);check(cancelled.cancel());check(!cancelled.cancel());throwsIO(cancelled::startInstall);check(!cancelled.installStarted());
        Operation late=new Operation(0);late.startInstall();late.cancel();check(late.installStarted());throwsIO(late::check);
        check(WatchFlow.savedEndpoint("192.168.1.8",5000,"watch","serial").endpoint().port()==5000);
        check(WatchFlow.savedEndpoint("192.168.1.8",5000,"watch","")==null);
        check(WatchFlow.savedEndpoint("8.8.8.8",5000,"watch","serial")==null);
        check(WatchFlow.savedEndpoint("192.168.1.8",0,"watch","serial")==null);
        var network=new java.net.ConnectException("Connection refused");
        check(WatchFlow.reconnectAllowed(1,true,false,false,network));
        check(WatchFlow.reconnectAllowed(2,true,false,false,network));
        check(!WatchFlow.reconnectAllowed(3,true,false,false,network));
        check(!WatchFlow.reconnectAllowed(1,false,false,false,network));
        check(!WatchFlow.reconnectAllowed(1,true,true,false,network));
        check(!WatchFlow.reconnectAllowed(1,true,false,true,network));
        check(!WatchFlow.reconnectAllowed(1,true,false,false,new IOException("Pairing required")));
        check(!WatchFlow.reconnectAllowed(1,true,false,false,new javax.net.ssl.SSLException("bad")));
        var changedSerial=new WatchFlow.Candidate("adb-SERIAL-new",new TransferCore.Endpoint("192.168.9.1",5002));
        check(WatchFlow.select(List.of(changedSerial),null,"adb-SERIAL-old","192.168.1.8",true,"SERIAL").equals(changedSerial));
        check(WatchFlow.select(List.of(changedSerial),null,"adb-SERIAL-old","192.168.1.8",true,"SER")==null);
        check(WatchFlow.freshCandidate(List.of(old,changedSerial),null,"watch","192.168.1.8",true,"SERIAL",Map.of(old.endpoint(),1),false).equals(changedSerial));
        check(WatchFlow.freshCandidate(List.of(old),null,"watch","192.168.1.8",true,"SERIAL",Map.of(old.endpoint(),1),false)==null);
        check(WatchFlow.freshCandidate(List.of(old),null,"watch","192.168.1.8",true,"SERIAL",Map.of(old.endpoint(),1),true).equals(old));
        check(WatchFlow.freshCandidate(List.of(old),null,"watch","192.168.1.8",true,"SERIAL",Map.of(old.endpoint(),2),true)==null);
        var present=TransferCore.VersionStatus.PRESENT;var absent=TransferCore.VersionStatus.NOT_FOUND;var unknownStatus=TransferCore.VersionStatus.UNKNOWN;
        check(TransferCore.versionStatus("package:com.test.app versionCode:2","com.test.app",2)==present);
        check(TransferCore.versionStatus("package:com.test.app versionCode:4294967297","com.test.app",4294967297L)==present);
        check(TransferCore.versionStatus("package:com.test.app versionCode:1","com.test.app",2)==absent);
        check(TransferCore.versionStatus("package:com.test.app2 versionCode:2","com.test.app",2)==absent);
        check(TransferCore.versionStatus("","com.test.app",2)==absent);
        for(String bad:List.of("error","package:com.test.app","package:com.test.app versionCode:2\n[Watch exit status 1]","package:com.test.app versionCode:2\npackage:com.test.app versionCode:1","package:com.test.app versionCode:999999999999999999999"))check(TransferCore.versionStatus(bad,"com.test.app",2)==unknownStatus);
        check(TransferCore.installRejected("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]\n[Watch exit status 1]"));
        check(!TransferCore.installRejected("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]"));
        check(!TransferCore.installRejected("Success\n[Watch exit status 1]"));
        check(!TransferCore.installRejected("Failure [bad]\n[Watch exit status 0]"));
        check(WatchFlow.next(false,true,false,false,true)==WatchFlow.Action.CHECK);
        check(WatchFlow.next(false,true,true,true,true)==WatchFlow.Action.CHECK);
        check(WatchFlow.next(false,false,true,false,true)==WatchFlow.Action.PAIR);
        check(WatchFlow.next(true,true,true,false,true)==WatchFlow.Action.BUSY);
        // Fragmented streams and deterministic protocol sizes around frame boundaries.
        for(int len:new int[]{1,7,4096,65535,65536,65537,131072,131073}){
            byte[] sample=new byte[len];new Random(len).nextBytes(sample);
            ByteArrayOutputStream packet=new ByteArrayOutputStream();
            InputStream fragment=new ByteArrayInputStream(ack.toByteArray()){@Override public synchronized int read(byte[] b,int off,int n){return super.read(b,off,Math.min(n,1));}};
            TransferCore.push(new ByteArrayInputStream(sample),len,fragment,packet,path,(n,t)->check(n<=t));
            check(packet.size()>len);
        }
        System.out.println("PASS: "+checks+" JVM smoke assertions");
    }
}
