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
final class AdbClient extends AbsAdbConnectionManager {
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
            key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(TransferCore.readExact(in, length)));
            length = in.readInt();
            if (length < 1 || length > 8192) throw new IOException("Invalid saved certificate.");
            certificate = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(TransferCore.readExact(in, length)));
        }
        setApi(30); // Galaxy Watch7 uses modern authenticated wireless ADB.
        setTimeout(12, TimeUnit.SECONDS);
        setThrowOnUnauthorised(true);
    }
    @Override protected PrivateKey getPrivateKey() { return key; }
    @Override protected Certificate getCertificate() { return certificate; }
    @Override protected String getDeviceName() { return "WatchTransfer"; }

    String command(String command) throws Exception {
        try (AdbStream stream = openStream("shell:" + command)) {
            InputStream in = stream.openInputStream();
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buf = new byte[4096]; int count;
            while ((count = in.read(buf)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Cancelled");
                if (count == 0) continue;
                if (output.size() + count > 65536) throw new IOException("Unexpected response from watch.");
                output.write(buf, 0, count);
            }
            return output.toString(StandardCharsets.UTF_8.name()).trim();
        }
    }
    String identify() throws Exception {
        String features = command("pm list features");
        if (!features.contains("android.hardware.type.watch")) throw new IOException("This device is not a Wear OS watch. No APK was sent.");
        String model = command("getprop ro.product.model");
        String manufacturer = command("getprop ro.product.manufacturer");
        return manufacturer + " " + model;
    }
    interface Listener { void stage(String message, int percentage); }
    void install(File apk, String packageName, Listener listener) throws Exception {
        if (!TransferCore.PACKAGE.matcher(packageName).matches()) throw new IOException("Invalid package name.");
        String remote = "/data/local/tmp/watchtransfer-" + UUID.randomUUID().toString().replace("-", "") + ".apk";
        try {
            listener.stage("Transferring APK…", 0);
            try (AdbStream stream = openStream("sync:"); InputStream file = new FileInputStream(apk)) {
                TransferCore.push(file, apk.length(), stream.openInputStream(), stream.openOutputStream(), remote,
                    (sent,total) -> listener.stage("Transferring APK…", (int)(sent * 100 / total)));
            }
            listener.stage("Installing on watch…", -1);
            String outcome = command("pm install -r " + remote);
            if (!TransferCore.installSucceeded(outcome)) throw new IOException(TransferCore.explain(outcome) + "\nWatch response: " + outcome);
            listener.stage("Verifying installation…", -1);
            String path = command("pm path " + packageName);
            if (!path.startsWith("package:")) throw new IOException("The watch reported success but the installed package could not be verified.");
        } finally {
            // No uninstall or destructive recovery, even if an update fails.
            if (isConnected() && !Thread.currentThread().isInterrupted()) {
                try { command("rm -f " + remote); } catch (Exception ignored) {}
            }
        }
    }
}
