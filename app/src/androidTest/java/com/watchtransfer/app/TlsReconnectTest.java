package com.watchtransfer.app;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.nio.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;

/** Real libadb Android TCP/STLS/TLS 1.3 handshakes, not the UI fake.
 * The loopback peer requires the saved client certificate on every connection.
 * It implements only the ADB connection handshake, not a real Wear OS daemon. */
@RunWith(AndroidJUnit4.class)
public class TlsReconnectTest {
    private static final int CNXN=0x4e584e43,STLS=0x534c5453;
    private static final int VERSION=0x01000001;
    @Test public void actualAdbTransportReconnectsToThreeDifferentPortsWithSameKey()throws Exception{
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        File identity=new File(context.getNoBackupFilesDir(),"adb-identity.bin");identity.delete();
        try{
            byte[] fingerprint;
            SSLContext serverContext;
            try(AdbClient first=new AdbClient(context)){
                fingerprint=first.getCertificate().getEncoded();
                serverContext=serverContext((X509Certificate)first.getCertificate());
                try(Peer server=new Peer(serverContext)){assertTrue(first.connect("127.0.0.1",server.port()));assertTrue(first.isConnected());server.assertAuthenticated();}
            }
            // The underlying library caches TLS context process-wide and closes
            // borrowed keys. A fresh manager must still authenticate after cleanup.
            for(int i=0;i<2;i++){
                try(AdbClient next=new AdbClient(context);Peer server=new Peer(serverContext)){
                    assertArrayEquals(fingerprint,next.getCertificate().getEncoded());
                    assertTrue(next.connect("127.0.0.1",server.port()));assertTrue(next.isConnected());server.assertAuthenticated();
                }
            }
        }finally{identity.delete();}
    }
    private static SSLContext serverContext(X509Certificate expected)throws Exception{
        var generator=KeyPairGenerator.getInstance("RSA");generator.initialize(2048);var pair=generator.generateKeyPair();
        var provider=new BouncyCastleProvider();var name=new X500Name("CN=Loopback QA peer");long now=System.currentTimeMillis();
        var holder=new JcaX509v3CertificateBuilder(name,BigInteger.valueOf(42),new Date(now-60000),new Date(now+3600000),name,pair.getPublic())
            .build(new JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(pair.getPrivate()));
        X509Certificate certificate=new JcaX509CertificateConverter().setProvider(provider).getCertificate(holder);
        KeyStore ks=KeyStore.getInstance("PKCS12");ks.load(null,null);char[] password="test-only".toCharArray();
        ks.setKeyEntry("peer",pair.getPrivate(),password,new java.security.cert.Certificate[]{certificate});
        KeyManagerFactory km=KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());km.init(ks,password);
        SSLContext ssl=SSLContext.getInstance("TLSv1.3");
        ssl.init(km.getKeyManagers(),new TrustManager[]{new X509TrustManager(){
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[]{expected};}
            public void checkClientTrusted(X509Certificate[] chain,String authType)throws java.security.cert.CertificateException{
                if(chain==null||chain.length<1||!expected.equals(chain[0]))throw new java.security.cert.CertificateException("Unexpected QA client certificate");
            }
            public void checkServerTrusted(X509Certificate[] chain,String authType)throws java.security.cert.CertificateException{throw new java.security.cert.CertificateException("Server only");}
        }},new SecureRandom());
        return ssl;
    }
    private static int receive(InputStream in)throws Exception{
        ByteBuffer b=ByteBuffer.wrap(TransferCore.readExact(in,24)).order(ByteOrder.LITTLE_ENDIAN);
        int cmd=b.getInt();b.getInt();b.getInt();int len=b.getInt();b.getInt();assertEquals(cmd^(-1),b.getInt());
        assertTrue(len>=0&&len<=1024*1024);TransferCore.readExact(in,len);return cmd;
    }
    private static void send(OutputStream out,int command,int arg0,int arg1,byte[] payload)throws IOException{
        int checksum=0;for(byte value:payload)checksum+=(value&255);
        out.write(ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putInt(command).putInt(arg0).putInt(arg1).putInt(payload.length).putInt(checksum).putInt(command^(-1)).array());
        out.write(payload);out.flush();
    }
    private static final class Peer implements AutoCloseable{
        private final ServerSocket server;
        private final ExecutorService worker=Executors.newSingleThreadExecutor();
        private final CompletableFuture<Boolean> authenticated=new CompletableFuture<>();
        private volatile Socket raw;
        Peer(SSLContext context)throws IOException{
            server=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"));server.setSoTimeout(10000);
            worker.submit(()->{
                try{
                    // The production client's bounded TCP preflight sends no ADB
                    // bytes and closes. Accept that probe before the TLS session.
                    try(Socket probe=server.accept()){probe.setSoTimeout(5000);assertEquals(-1,probe.getInputStream().read());}
                    try(Socket socket=server.accept()){
                    raw=socket;socket.setSoTimeout(10000);
                    assertEquals(CNXN,receive(socket.getInputStream()));
                    send(socket.getOutputStream(),STLS,0x01000000,0,new byte[0]);assertEquals(STLS,receive(socket.getInputStream()));
                    try(SSLSocket tls=(SSLSocket)context.getSocketFactory().createSocket(socket,"127.0.0.1",port(),true)){
                        tls.setUseClientMode(false);tls.setNeedClientAuth(true);tls.setEnabledProtocols(new String[]{"TLSv1.3"});tls.startHandshake();
                        assertEquals("TLSv1.3",tls.getSession().getProtocol());
                        send(tls.getOutputStream(),CNXN,VERSION,256*1024,"device::\0".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        authenticated.complete(true);
                        // Keep the connection alive until the client closes it.
                        while(tls.getInputStream().read()!=-1){}
                    }
                    }
                }catch(Throwable failure){authenticated.completeExceptionally(failure);}
            });
        }
        int port(){return server.getLocalPort();}
        void assertAuthenticated()throws Exception{assertTrue(authenticated.get(12,TimeUnit.SECONDS));}
        public void close()throws IOException{if(raw!=null)raw.close();server.close();worker.shutdownNow();}
    }
}
