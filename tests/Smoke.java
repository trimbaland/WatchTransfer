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
        System.out.println("PASS: "+checks+" JVM smoke assertions");
    }
}
