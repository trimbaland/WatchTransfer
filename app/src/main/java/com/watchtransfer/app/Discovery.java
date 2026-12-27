package com.watchtransfer.app;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import java.util.*;

/** Discovers only the two modern wireless ADB service types; no port scanning. */
final class Discovery {
    static final String PAIR = "_adb-tls-pairing._tcp.";
    static final String CONNECT = "_adb-tls-connect._tcp.";
    record Device(String name, String type, TransferCore.Endpoint endpoint) {}
    interface Listener { void changed(List<Device> devices); }
    private final NsdManager nsd;
    private final WifiManager wifi;
    private final Listener callback;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String,Device> found = new LinkedHashMap<>();
    private final Map<String,Integer> visible = new HashMap<>();
    private record Request(NsdServiceInfo info,int revision,int attempt){}
    private final ArrayDeque<Request> pending = new ArrayDeque<>();
    private int revision;
    private final List<NsdManager.DiscoveryListener> active = new ArrayList<>();
    private WifiManager.MulticastLock lock;
    private boolean running, resolving;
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
        discover(PAIR); discover(CONNECT);
    }
    void stop() {
        running = false; generation++;
        for (var listener : active) {
            try { nsd.stopServiceDiscovery(listener); } catch (Exception ignored) {}
        }
        active.clear(); pending.clear(); found.clear(); visible.clear(); resolving = false;
        if (lock != null && lock.isHeld()) lock.release();
        lock = null; publish();
    }
    private String key(NsdServiceInfo info) { return info.getServiceType() + "|" + info.getServiceName(); }
    private void discover(String type) {
        final int gen = generation;
        var listener = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String t) {}
            @Override public void onDiscoveryStopped(String t) {}
            @Override public void onStartDiscoveryFailed(String t, int e) {}
            @Override public void onStopDiscoveryFailed(String t, int e) {}
            @Override public void onServiceFound(NsdServiceInfo info) {
                main.post(() -> {
                    if (!running || generation != gen || visible.containsKey(key(info))) return;
                    int rev=++revision;visible.put(key(info),rev);
                    pending.add(new Request(info,rev,0)); resolveNext();
                });
            }
            @Override public void onServiceLost(NsdServiceInfo info) {
                main.post(() -> {
                    if (!running || generation != gen) return;
                    visible.remove(key(info)); found.remove(key(info)); pending.removeIf(s -> key(s.info()).equals(key(info))); publish();
                });
            }
        };
        try { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener); active.add(listener); }
        catch (Exception ignored) { /* Manual fallback remains available. */ }
    }
    private void resolveNext() {
        if (!running || resolving || pending.isEmpty()) return;
        final int gen = generation;
        Request request=pending.remove(); NsdServiceInfo info=request.info();
        if(!Objects.equals(visible.get(key(info)),request.revision())){resolveNext();return;}
        resolving=true;
        try {
            nsd.resolveService(info,new NsdManager.ResolveListener(){
                @Override public void onResolveFailed(NsdServiceInfo i,int e){
                    main.post(()->retryOrNext(gen,request));
                }
                @Override public void onServiceResolved(NsdServiceInfo i){
                    main.post(()->{
                        if(generation!=gen||!running)return;
                        resolving=false;
                        try {
                            if(Objects.equals(visible.get(key(info)),request.revision())&&i.getHost()!=null){
                                String type=info.getServiceType().contains("pairing")?PAIR:CONNECT;
                                var endpoint=new TransferCore.Endpoint(i.getHost().getHostAddress(),i.getPort());
                                found.put(key(info),new Device(i.getServiceName(),type,endpoint));
                            }
                        }catch(Exception ignored){}
                        publish();resolveNext();
                    });
                }
            });
        }catch(Exception e){retryOrNext(gen,request);}
    }
    private void retryOrNext(int gen,Request request){
        if(generation!=gen||!running)return;
        resolving=false;
        if(request.attempt()<2&&Objects.equals(visible.get(key(request.info())),request.revision())){
            main.postDelayed(()->{
                if(generation==gen&&running&&Objects.equals(visible.get(key(request.info())),request.revision())){
                    pending.add(new Request(request.info(),request.revision(),request.attempt()+1));resolveNext();
                }
            },700L*(request.attempt()+1));
        }
        resolveNext();
    }
    private void publish() { callback.changed(new ArrayList<>(found.values())); }
}
