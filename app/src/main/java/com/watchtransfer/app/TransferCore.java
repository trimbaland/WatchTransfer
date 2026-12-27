package com.watchtransfer.app;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** Small, platform-independent validation and ADB sync protocol. */
final class TransferCore {
    private TransferCore() {}
    static final long MAX_APK = 512L * 1024 * 1024;
    static final Pattern PACKAGE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+");
    record Endpoint(String host, int port) {
        Endpoint {
            if (!isLocalIpv4(host) || port < 1 || port > 65535)
                throw new IllegalArgumentException("Enter the watch’s local IPv4 address and port.");
        }
        @Override public String toString() { return host + ":" + port; }
        static Endpoint parse(String value) {
            String[] bits = value.trim().split(":", -1);
            if (bits.length != 2) throw new IllegalArgumentException("Enter IP:port as displayed on the watch.");
            try { return new Endpoint(bits[0].trim(), Integer.parseInt(bits[1].trim())); }
            catch (NumberFormatException e) { throw new IllegalArgumentException("The port must be a number between 1 and 65535."); }
        }
    }
    static boolean isLocalIpv4(String host) {
        if (host == null || !host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return false;
        String[] p = host.split("\\.");
        int[] n = new int[4];
        for (int i = 0; i < 4; i++) {
            if (p[i].length() > 1 && p[i].startsWith("0")) return false;
            n[i] = Integer.parseInt(p[i]); if (n[i] > 255) return false;
        }
        return n[0] == 10 || (n[0] == 172 && n[1] >= 16 && n[1] <= 31)
                || (n[0] == 192 && n[1] == 168) || (n[0] == 169 && n[1] == 254);
    }
    static boolean validCode(String code) { return code != null && code.matches("[0-9]{6}"); }

    /** A shell response is complete only after the unique end marker and exit status arrive. */
    static String readShell(InputStream in, String marker) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        String prefix = "\n" + marker + ":";
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Cancelled");
            int n = in.read(buf);
            if (n < 0) throw new EOFException("Watch disconnected before command completion.");
            if (n == 0) continue;
            if (out.size() + n > 65536) throw new IOException("Unexpected response from watch.");
            out.write(buf, 0, n);
            String text = out.toString(StandardCharsets.UTF_8.name()).replace("\r\n", "\n");
            int start = text.indexOf(prefix);
            if (start >= 0) {
                int end = text.indexOf('\n', start + prefix.length());
                if (end >= 0) {
                    String status = text.substring(start + prefix.length(), end);
                    if (!status.matches("[0-9]{1,3}")) throw new IOException("Invalid shell completion response.");
                    String result = text.substring(0, start).trim();
                    return status.equals("0") ? result : result + "\n[Watch exit status " + status + "]";
                }
            }
        }
    }
    static boolean versionVerified(String output,String packageName,long expectedVersion) {
        if(output==null||!PACKAGE.matcher(packageName).matches()||expectedVersion<0||output.contains("[Watch exit status"))return false;
        String expected="package:"+packageName+" versionCode:"+expectedVersion;
        for(String line:output.split("\r?\n"))if(line.trim().equals(expected))return true;
        return false;
    }
    /** A completed, parseable package listing can prove presence or absence;
     * an incomplete or malformed response must never authorize retry. */
    enum VersionStatus { PRESENT, NOT_FOUND, UNKNOWN }
    static VersionStatus versionStatus(String output,String packageName,long expectedVersion){
        if(output==null||packageName==null||!PACKAGE.matcher(packageName).matches()||expectedVersion<0||output.contains("[Watch exit status"))return VersionStatus.UNKNOWN;
        if(output.isBlank())return VersionStatus.NOT_FOUND;
        boolean found=false,match=false;
        for(String line:output.split("\r?\n")){
            if(line.isBlank())continue;
            String value=line.trim();
            if(!value.startsWith("package:")||!value.contains(" versionCode:"))return VersionStatus.UNKNOWN;
            int sep=value.indexOf(" versionCode:");
            String pkg=value.substring(8,sep),vc=value.substring(sep+13);
            if(!PACKAGE.matcher(pkg).matches()||!vc.matches("[0-9]+"))return VersionStatus.UNKNOWN;
            long code;try{code=Long.parseLong(vc);}catch(NumberFormatException e){return VersionStatus.UNKNOWN;}
            if(pkg.equals(packageName)){if(found)return VersionStatus.UNKNOWN;found=true;match=code==expectedVersion;}
        }
        return match?VersionStatus.PRESENT:VersionStatus.NOT_FOUND;
    }
    static boolean installRejected(String response){
        if(response==null)return false;
        // Only an explicit package-manager rejection with completed nonzero
        // shell exit status proves it did not report success.
        return response.matches("(?s)^Failure \\[.+\\]\\s*\\[Watch exit status [1-9][0-9]{0,2}\\]$");
    }
    static boolean installSucceeded(String result) {
        return result != null && result.trim().equals("Success");
    }
    static String explain(String output) {
        String s = output == null ? "" : output.toUpperCase(Locale.ROOT);
        if (s.contains("UPDATE_INCOMPATIBLE") || s.contains("SIGNATURE")) return "This version was signed with a different key. Get an APK signed like the installed version. WatchTransfer will not uninstall it or erase its data.";
        if (s.contains("VERSION_DOWNGRADE")) return "The watch already has a newer version. Choose a newer APK.";
        if (s.contains("NO_MATCHING_ABIS")) return "This APK does not support the watch’s processor. Choose the watch/arm64 build.";
        if (s.contains("OLDER_SDK") || s.contains("NEWER_SDK")) return "This APK is incompatible with the watch’s Android version.";
        if (s.contains("INSUFFICIENT_STORAGE")) return "The watch is low on storage. Free some space and retry.";
        if (s.contains("MISSING_SPLIT")) return "This is part of a split app. Choose a standalone or universal watch APK.";
        if (s.contains("PARSE_FAILED") || s.contains("INVALID_APK")) return "The file is not a valid standalone APK, or it was corrupted.";
        if (s.contains("USER_RESTRICTED")) return "The watch blocked the installation. Check its security and developer settings.";
        return "The watch did not confirm installation. Check that wireless debugging is still enabled and retry.";
    }
    interface Progress { void bytes(long sent, long total) throws IOException; }
    // ADB File Sync v1 protocol. No path or shell command is derived from an external filename.
    static void push(InputStream file, long length, InputStream reply, OutputStream out,
                     String remote, Progress progress) throws IOException {
        if (length <= 0 || length > MAX_APK) throw new IOException("Unsupported APK size.");
        if (!remote.matches("/data/local/tmp/watchtransfer-[a-f0-9]+\\.apk")) throw new IOException("Invalid staging path.");
        byte[] target = (remote + ",33200").getBytes(StandardCharsets.UTF_8); // S_IFREG | 0660
        writeHeader(out, "SEND", target.length); out.write(target); out.flush();
        byte[] buf = new byte[64 * 1024]; long sent = 0;
        for (int count; (count = file.read(buf)) != -1;) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Transfer cancelled.");
            if (count == 0) continue;
            if (sent + count > length) throw new IOException("APK changed during transfer.");
            writeHeader(out, "DATA", count); out.write(buf, 0, count); out.flush();
            sent += count; progress.bytes(sent, length);
        }
        if (sent != length) throw new EOFException("APK was incomplete.");
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Transfer cancelled.");
        writeHeader(out, "DONE", (int)(System.currentTimeMillis() / 1000)); out.flush();
        String result = new String(readExact(reply, 4), StandardCharsets.US_ASCII);
        int size = readInt(reply);
        if ("OKAY".equals(result) && size == 0) return;
        if ("FAIL".equals(result) && size >= 0 && size <= 8192)
            throw new IOException("Watch rejected transfer: " + new String(readExact(reply, size), StandardCharsets.UTF_8));
        throw new IOException("Watch did not acknowledge the transfer.");
    }
    static byte[] readExact(InputStream in, int length) throws IOException {
        byte[] bytes = new byte[length]; int offset = 0;
        while (offset < length) {
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Cancelled");
            int n = in.read(bytes, offset, length - offset);
            if (n < 0) throw new EOFException("Watch disconnected.");
            if (n > 0) offset += n;
        }
        return bytes;
    }
    static int readInt(InputStream in) throws IOException {
        byte[] b = readExact(in, 4);
        return (b[0]&255) | ((b[1]&255)<<8) | ((b[2]&255)<<16) | ((b[3]&255)<<24);
    }
    static void writeHeader(OutputStream out, String command, int value) throws IOException {
        out.write(command.getBytes(StandardCharsets.US_ASCII));
        for (int i = 0; i < 4; i++) out.write(value >>> (i*8) & 255);
    }
}
