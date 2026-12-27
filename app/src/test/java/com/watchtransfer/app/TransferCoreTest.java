package com.watchtransfer.app;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.util.*;
import java.nio.charset.StandardCharsets;

public class TransferCoreTest {
    static final String REMOTE="/data/local/tmp/watchtransfer-a012.apk";
    static byte[] reply(String status, String detail) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] data=detail.getBytes(StandardCharsets.UTF_8);
        TransferCore.writeHeader(out,status,data.length);out.write(data);return out.toByteArray();
    }
    @Test public void addressesAndCodes() {
        assertEquals("192.168.1.9:42000",TransferCore.Endpoint.parse("192.168.1.9:42000").toString());
        assertTrue(TransferCore.validCode("012345"));
        assertFalse(TransferCore.validCode("12345"));
        assertFalse(TransferCore.validCode("12345a"));
        for(String a:List.of("8.8.8.8:1234","127.0.0.1:1234","192.168.01.3:2","192.168.1.3:0","192.168.1.3:65536","bad:13","192.168.1.3")) {
            assertThrows(a,IllegalArgumentException.class,()->TransferCore.Endpoint.parse(a));
        }
    }
    @Test public void successMustBeExact() {
        assertTrue(TransferCore.installSucceeded("Success\n"));
        for(String f:List.of("","Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]","Success\nFailure","100%","success"))assertFalse(TransferCore.installSucceeded(f));
    }
    @Test public void syncProtocolMultiChunkAndAck() throws Exception {
        byte[] apk=new byte[140000];new Random(1).nextBytes(apk);
        ByteArrayOutputStream sent=new ByteArrayOutputStream();
        ArrayList<Long> progress=new ArrayList<>();
        TransferCore.push(new ByteArrayInputStream(apk),apk.length,new ByteArrayInputStream(reply("OKAY","")),sent,REMOTE,(n,t)->progress.add(n));
        DataInputStream in=new DataInputStream(new ByteArrayInputStream(sent.toByteArray()));
        assertEquals("SEND",new String(TransferCore.readExact(in,4),StandardCharsets.US_ASCII));
        assertEquals(REMOTE+",33200",new String(TransferCore.readExact(in,TransferCore.readInt(in)),StandardCharsets.US_ASCII));
        ByteArrayOutputStream reassembled=new ByteArrayOutputStream();
        for(int i=0;i<3;i++){assertEquals("DATA",new String(TransferCore.readExact(in,4),StandardCharsets.US_ASCII));int bytes=TransferCore.readInt(in);assertTrue(bytes<=65536);reassembled.write(TransferCore.readExact(in,bytes));}
        assertEquals("DONE",new String(TransferCore.readExact(in,4),StandardCharsets.US_ASCII));TransferCore.readInt(in);
        assertEquals(0,in.available());assertArrayEquals(apk,reassembled.toByteArray());
        assertEquals(Long.valueOf(apk.length),progress.get(progress.size()-1));assertEquals(3,progress.size());
    }
    @Test public void incompleteOrRejectedTransferIsFailure() throws Exception {
        byte[] apk={1,2,3};
        assertThrows(IOException.class,()->TransferCore.push(new ByteArrayInputStream(apk),4,new ByteArrayInputStream(reply("OKAY","")),new ByteArrayOutputStream(),REMOTE,(n,t)->{}));
        assertThrows(IOException.class,()->TransferCore.push(new ByteArrayInputStream(apk),3,new ByteArrayInputStream(reply("FAIL","no space")),new ByteArrayOutputStream(),REMOTE,(n,t)->{}));
        assertThrows(IOException.class,()->TransferCore.push(new ByteArrayInputStream(apk),3,new ByteArrayInputStream(new byte[0]),new ByteArrayOutputStream(),REMOTE,(n,t)->{}));
        assertThrows(IOException.class,()->TransferCore.push(new ByteArrayInputStream(apk),3,new ByteArrayInputStream(reply("OKAY","")),new ByteArrayOutputStream(),"/data/local/tmp/a;rm", (n,t)->{}));
    }
    @Test public void cancellationStopsBeforeDone() throws Exception {
        ByteArrayOutputStream sent=new ByteArrayOutputStream();
        assertThrows(InterruptedIOException.class,()->TransferCore.push(new ByteArrayInputStream(new byte[65537]),65537,new ByteArrayInputStream(reply("OKAY","")),sent,REMOTE,(n,t)->{throw new InterruptedIOException();}));
        assertFalse(new String(sent.toByteArray(),StandardCharsets.ISO_8859_1).contains("DONE"));
    }
    @Test public void shellRequiresUniqueCompletionMarker() throws Exception {
        String m="WATCHTRANSFER_ab";
        assertEquals("Success",TransferCore.readShell(new ByteArrayInputStream(("Success\r\n"+m+":0\r\n").getBytes(StandardCharsets.UTF_8)),m));
        assertFalse(TransferCore.installSucceeded(TransferCore.readShell(new ByteArrayInputStream(("Success\n"+m+":1\n").getBytes(StandardCharsets.UTF_8)),m)));
        assertThrows(IOException.class,()->TransferCore.readShell(new ByteArrayInputStream("Success".getBytes(StandardCharsets.UTF_8)),m));
    }
    @Test public void recoveryOnlyTrustsCompletePackageVersionListing(){
        var present=TransferCore.VersionStatus.PRESENT;var absent=TransferCore.VersionStatus.NOT_FOUND;var unknown=TransferCore.VersionStatus.UNKNOWN;
        assertEquals(present,TransferCore.versionStatus("package:com.test.app versionCode:2","com.test.app",2));
        assertEquals(present,TransferCore.versionStatus("package:com.test.app versionCode:4294967297","com.test.app",4294967297L));
        assertEquals(absent,TransferCore.versionStatus("package:com.test.app versionCode:1","com.test.app",2));
        assertEquals(absent,TransferCore.versionStatus("package:com.test.app2 versionCode:2","com.test.app",2));
        assertEquals(absent,TransferCore.versionStatus("","com.test.app",2));
        for(String bad:List.of("error","package:com.test.app","package:com.test.app versionCode:2\n[Watch exit status 1]","package:com.test.app versionCode:2\npackage:com.test.app versionCode:1","package:com.test.app versionCode:999999999999999999999"))
            assertEquals(unknown,TransferCore.versionStatus(bad,"com.test.app",2));
    }
    @Test public void explicitPackageManagerRejectionRequiresCompletedNonzeroStatus(){
        assertTrue(TransferCore.installRejected("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]\n[Watch exit status 1]"));
        for(String bad:List.of("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE]","Success\n[Watch exit status 1]","[Watch exit status 1]","Failure [bad]\n[Watch exit status 0]"))
            assertFalse(TransferCore.installRejected(bad));
    }
    @Test public void friendlyErrorsDoNotRecommendDeletingApps() {
        assertTrue(TransferCore.explain("INSTALL_FAILED_UPDATE_INCOMPATIBLE").contains("different key"));
        assertTrue(TransferCore.explain("INSTALL_FAILED_VERSION_DOWNGRADE").contains("newer"));
        assertTrue(TransferCore.explain("INSTALL_FAILED_MISSING_SPLIT").contains("split"));
        assertTrue(TransferCore.explain("INSTALL_FAILED_INSUFFICIENT_STORAGE").contains("storage"));
    }
}
