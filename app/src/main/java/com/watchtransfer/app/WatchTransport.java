package com.watchtransfer.app;
import java.io.File;

/** Narrow, replaceable transport boundary. No arbitrary shell commands reachable from UI. */
interface WatchTransport {
    record Identity(String model,String serial){}
    interface Listener{void stage(String message,int percentage);}
    interface Factory{WatchTransport create() throws Exception;}
    boolean pair(String host,int port,String code) throws Exception;
    boolean connect(String host,int port) throws Exception;
    boolean isConnected();
    Identity identify() throws Exception;
    void install(File apk,String pkg,long versionCode,Operation operation,Listener listener) throws Exception;
    void disconnect() throws Exception;
    void close() throws Exception;
}
