package com.watchtransfer.app;

import android.content.Context;
import android.os.Build;
import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import java.io.*;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Date;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

/** Owns a single debug transport; never exposes arbitrary shell commands to the UI. */
final class AdbClient extends AbsAdbConnectionManager implements WatchTransport {
    private final Context context;
    private final PrivateKey key;
    private final Certificate certificate;
    AdbClient(Context context) throws Exception {
        this.context = context.getApplicationContext();
        // App-private credential, excluded from backups. Never committed or logged.
        File identity = new File(context.getNoBackupFilesDir(), "adb-identity.bin");
        if (!identity.exists()) {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            java.security.KeyPair pair = generator.generateKeyPair();
            X500Name name = new X500Name("CN=WatchTransfer");
            long now = System.currentTimeMillis();
            var provider = new BouncyCastleProvider();
            var signer = new JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(pair.getPrivate());
            var holder = new JcaX509v3CertificateBuilder(name, new BigInteger(120, new SecureRandom()).add(BigInteger.ONE),
                    new Date(now - 86400000L), new Date(now + 315360000000L), name, pair.getPublic()).build(signer);
            Certificate cert = new JcaX509CertificateConverter().setProvider(provider).getCertificate(holder);
            File temp = new File(identity.getParentFile(), "adb-identity.tmp");
            try (DataOutputStream out = new DataOutputStream(new FileOutputStream(temp))) {
                byte[] pk = pair.getPrivate().getEncoded(), c = cert.getEncoded();
                out.writeInt(pk.length); out.write(pk); out.writeInt(c.length); out.write(c);
            }
            if (!temp.renameTo(identity)) throw new IOException("Could not save pairing identity.");
        }
        try (DataInputStream in = new DataInputStream(new FileInputStream(identity))) {
            int length = in.readInt();
            if (length < 1 || length > 8192) throw new IOException("Invalid saved key.");
            key = new RetainedRsaKey((java.security.interfaces.RSAPrivateCrtKey) KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(TransferCore.readExact(in, length))));
            length = in.readInt();
            if (length < 1 || length > 8192) throw new IOException("Invalid saved certificate.");
            certificate = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(TransferCore.readExact(in, length)));
        }
        setApi(30); // Galaxy Watch7 uses modern authenticated wireless ADB.
        setTimeout(8, TimeUnit.SECONDS);
        setThrowOnUnauthorised(true);
    }
    @Override protected PrivateKey getPrivateKey() { return key; }
    @Override protected Certificate getCertificate() { return certificate; }
    @Override protected String getDeviceName() { return "WatchTransfer"; }

    @Override public boolean connect(String host,int port) throws IOException,InterruptedException,io.github.muntashirakon.adb.AdbPairingRequiredException {
        // libadb opens its raw TCP socket without a connect timeout. A bounded
        // reachability check avoids its long OS timeout for stale ports/addresses.
        // It is not authentication: the actual TLS/ADB connection below still
        // has to complete and the watch serial must be verified before sending.
        try(java.net.Socket probe=new java.net.Socket()){
            probe.connect(new java.net.InetSocketAddress(host,port),2500);
        }
        if(Thread.currentThread().isInterrupted())throw new InterruptedException("Cancelled");
        return super.connect(host,port);
    }
    String command(String command) throws Exception {
        // The library's v3.1.1 stream can throw or wait after the peer closes.
        // A unique completion marker gives us both an end-of-command and an exit status
        // without relying on ambiguous shell EOF.
        String marker = "WATCHTRANSFER_" + UUID.randomUUID().toString().replace("-", "");
        String wrapped = command + "; printf '\\n%s:%s\\n' '" + marker + "' $?";
        try (AdbStream stream = openStream("shell:" + wrapped)) {
            return TransferCore.readShell(stream.openInputStream(), marker);
        }
    }
    @Override public Identity identify() throws Exception {
        String features = command("pm list features");
        if (features.contains("[Watch exit status") || !features.contains("feature:android.hardware.type.watch")) throw new WatchTransport.IdentityRejected("Not a Wear OS watch. Nothing was installed.");
        String model = command("getprop ro.product.model");
        String manufacturer = command("getprop ro.product.manufacturer");
        if(model.isBlank()||model.contains("[Watch exit status")||manufacturer.contains("[Watch exit status"))
            throw new IOException("Could not identify the watch.");
        String serial = command("getprop ro.serialno");
        if(serial.isBlank()||serial.equalsIgnoreCase("unknown")||serial.contains("[Watch exit status"))serial="";
        return new Identity((manufacturer+" "+model).trim(),serial);
    }
    @Override public void install(File apk, String packageName, long versionCode, Operation operation, Listener listener) throws Exception {
        if (!TransferCore.PACKAGE.matcher(packageName).matches()) throw new IOException("Invalid package name.");
        String remote = "/data/local/tmp/watchtransfer-" + UUID.randomUUID().toString().replace("-", "") + ".apk";
        try {
            operation.check();
            listener.stage("Transferring APK…", 0);
            try (AdbStream stream = openStream("sync:"); InputStream file = new FileInputStream(apk)) {
                TransferCore.push(file, apk.length(), stream.openInputStream(), stream.openOutputStream(), remote,
                    (sent,total) -> {operation.check();listener.stage("Transferring APK…", (int)(sent * 100 / total));});
            }
            operation.startInstall();
            listener.stage("Installing on watch…", -1);
            String outcome = command("pm install -r " + remote);
            if (!TransferCore.installSucceeded(outcome)){
                String message=TransferCore.explain(outcome)+"\nWatch response: "+outcome;
                if(TransferCore.installRejected(outcome))throw new WatchTransport.InstallRejected(message);
                throw new IOException(message);
            }
            operation.check();
            listener.stage("Verifying installation…", -1);
            if(checkVersion(packageName,versionCode)!=TransferCore.VersionStatus.PRESENT)
                throw new IOException("Android reported success, but the requested version could not be verified.");
        } finally {
            // No uninstall or destructive recovery, even if an update fails.
            if (!operation.cancelled() && isConnected() && !Thread.currentThread().isInterrupted()) {
                try { command("rm -f " + remote); } catch (Exception ignored) {}
            }
        }
    }
    @Override public TransferCore.VersionStatus checkVersion(String packageName,long versionCode)throws Exception{
        if(!TransferCore.PACKAGE.matcher(packageName).matches()||versionCode<0)throw new IOException("Invalid package metadata.");
        String installed=command("pm list packages --show-versioncode "+packageName);
        TransferCore.VersionStatus status=TransferCore.versionStatus(installed,packageName,versionCode);
        if(status==TransferCore.VersionStatus.PRESENT){
            String path=command("pm path "+packageName);
            if(!path.startsWith("package:")||path.contains("[Watch exit status"))return TransferCore.VersionStatus.UNKNOWN;
        }
        return status;
    }

}
