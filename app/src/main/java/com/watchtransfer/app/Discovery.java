package com.watchtransfer.app;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import java.net.InetAddress;
import java.util.*;

/** Track modern wireless ADB advertisements continuously (API 34+).
 * A service may change port/address without disappearing; a one-shot resolve
 * cannot reliably handle the second installation. */
final class Discovery {
    static final String PAIR = "_adb-tls-pairing._tcp.";
    static final String CONNECT = "_adb-tls-connect._tcp.";
    record Device(String name, String type, TransferCore.Endpoint endpoint) {}
    interface Listener { void changed(List<Device> devices); }
    private final NsdManager nsd;
    private final WifiManager wifi;
    private final Listener callback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String,List<Device>> found = new LinkedHashMap<>();
    private final Map<String,NsdManager.ServiceInfoCallback> tracking = new HashMap<>();
    private final Map<String,NsdServiceInfo> visible = new HashMap<>();
    private final List<NsdManager.DiscoveryListener> active = new ArrayList<>();
    private WifiManager.MulticastLock lock;
    private boolean running;
    private int generation;
    Discovery(Context context, Listener listener) {
        nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        callback = listener;
    }
    void start() {
        if (running) return;
        running = true; generation++;
        try {
            lock = wifi.createMulticastLock("WatchTransfer"); lock.setReferenceCounted(false); lock.acquire();
        } catch (Exception ignored) {}
        discover(PAIR,0); discover(CONNECT,0);
    }
    void stop() {
        running=false;generation++;
        for(var listener:active)try{nsd.stopServiceDiscovery(listener);}catch(Exception ignored){}
        active.clear();
        for(var listener:tracking.values())unregister(listener);
        tracking.clear();visible.clear();found.clear();
        if(lock!=null&&lock.isHeld())lock.release();
        lock=null;publish();
    }
    private String key(NsdServiceInfo i,String type){return type+"|"+i.getServiceName()+"|"+Objects.toString(i.getNetwork(),"");}
    private void discover(String type,int attempt) {
        final int gen=generation;
        var listener=new NsdManager.DiscoveryListener(){
            @Override public void onDiscoveryStarted(String t){}
            @Override public void onDiscoveryStopped(String t){}
            @Override public void onStartDiscoveryFailed(String t,int e){main.post(()->{
                if(!running||generation!=gen)return;
                active.remove(this);
                try{nsd.stopServiceDiscovery(this);}catch(Exception ignored){}
                retryDiscovery(type,attempt,gen);
            });}
            @Override public void onStopDiscoveryFailed(String t,int e){}
            @Override public void onServiceFound(NsdServiceInfo info){main.post(()->{
                if(!running||generation!=gen)return;
                String k=key(info,type);visible.put(k,info);
                if(!tracking.containsKey(k))track(k,info,type,gen,0);
            });}
            @Override public void onServiceLost(NsdServiceInfo info){main.post(()->{
                if(!running||generation!=gen)return;
                String k=key(info,type);visible.remove(k);found.remove(k);
                var listener=tracking.remove(k);if(listener!=null)unregister(listener);
                publish();
            });}
        };
        try{nsd.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,listener);active.add(listener);}
        catch(Exception ignored){retryDiscovery(type,attempt,gen);}
    }
    private void retryDiscovery(String type,int attempt,int gen){
        if(attempt<2) main.postDelayed(()->{if(running&&generation==gen)discover(type,attempt+1);},1000L*(attempt+1));
    }
    private void unregister(NsdManager.ServiceInfoCallback c){try{nsd.unregisterServiceInfoCallback(c);}catch(Exception ignored){}}
    private void track(String key,NsdServiceInfo info,String type,int gen,int attempt){
        if(!running||generation!=gen||!visible.containsKey(key)||tracking.containsKey(key))return;
        var listener=new NsdManager.ServiceInfoCallback(){
            private boolean current(){return running&&generation==gen&&tracking.get(key)==this;}
            @Override public void onServiceInfoCallbackRegistrationFailed(int errorCode){registrationFailed();}
            void registrationFailed(){
                if(!current())return;tracking.remove(key);found.remove(key);publish();
                if(attempt<2)main.postDelayed(()->track(key,info,type,gen,attempt+1),700L*(attempt+1));
            }
            @Override public void onServiceUpdated(NsdServiceInfo updated){
                if(!current())return;
                found.put(key,addresses(updated,type));publish();
            }
            @Override public void onServiceLost(){if(current()){found.remove(key);publish();}}
            @Override public void onServiceInfoCallbackUnregistered(){if(current()){tracking.remove(key);found.remove(key);publish();}}
        };
        tracking.put(key,listener);
        try{nsd.registerServiceInfoCallback(info,main::post,listener);}
        catch(Exception ignored){listener.registrationFailed();}
    }
    /** getHost() may return IPv6 even when IPv4 is also advertised. Never
     * discard the usable IPv4 address or guess a port. */
    static List<Device> addresses(NsdServiceInfo info,String type){
        Set<Device> out=new LinkedHashSet<>();
        for(InetAddress host:info.getHostAddresses()){
            try{out.add(new Device(info.getServiceName(),type,new TransferCore.Endpoint(host.getHostAddress(),info.getPort())));}
            catch(IllegalArgumentException ignored){}
        }
        return List.copyOf(out);
    }
    private void publish(){callback.changed(found.values().stream().flatMap(List::stream).distinct().toList());}
}
