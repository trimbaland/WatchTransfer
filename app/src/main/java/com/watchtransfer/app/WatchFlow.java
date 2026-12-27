package com.watchtransfer.app;

import java.util.*;

/** Pure workflow rules, independent of Android and the ADB implementation. */
final class WatchFlow {
    enum Action {
        PAIR("Pair my watch"), CHOOSE("Choose APK"), NEXT("Choose another APK"),
        INSTALL("Install on watch"), CHECK("Check installation"), BUSY("Working…");
        final String label; Action(String label){this.label=label;}
    }
    record Candidate(String service, TransferCore.Endpoint endpoint) {
        Candidate { Objects.requireNonNull(service); Objects.requireNonNull(endpoint); }
    }
    static Action next(boolean busy, boolean paired, boolean apkReady, boolean alreadyInstalled) {
        return next(busy,paired,apkReady,alreadyInstalled,false);
    }
    static Action next(boolean busy,boolean paired,boolean apkReady,boolean alreadyInstalled,boolean pending){
        if(busy)return Action.BUSY;
        if(!paired)return Action.PAIR;
        if(pending)return Action.CHECK;
        if(!apkReady)return Action.CHOOSE;
        if(alreadyInstalled)return Action.NEXT;
        return Action.INSTALL;
    }

    /**
     * A manual target must win over discovery until it is explicitly cleared.
     * Prefer the exact chosen or remembered service; do not silently switch targets.
     * A unique matching host is safe to try only after user-authorized pairing,
     * or when a previously verified serial will be checked before install.
     */
    static Candidate select(List<Candidate> current, Candidate manual, String preferredService,
                            String pairedHost, boolean permitHostFallback) {
        return select(current,manual,preferredService,pairedHost,permitHostFallback,"");
    }
    static Candidate select(List<Candidate> current,Candidate manual,String preferredService,
                            String pairedHost,boolean permitHostFallback,String verifiedSerial){
        current=current.stream().distinct().toList();
        if(manual!=null){
            if(manual.service().isEmpty())return manual;
            var matches=current.stream().filter(c->c.service().equals(manual.service())).toList();
            return matches.size()==1?matches.get(0):null;
        }
        if(preferredService!=null&&!preferredService.isEmpty()){
            var exact=current.stream().filter(c->c.service().equals(preferredService)).toList();
            if(exact.size()==1)return exact.get(0);
            if(exact.size()>1)return null;
        }
        // AOSP ADB service names normally include ro.serialno and a random
        // suffix. Match the complete serial boundary; still verify it live.
        if(verifiedSerial!=null&&!verifiedSerial.isBlank()){
            var matches=current.stream().filter(c->serialService(c.service(),verifiedSerial)).toList();
            if(matches.size()==1)return matches.get(0);
            if(matches.size()>1)return null;
        }
        if(!permitHostFallback||pairedHost==null||pairedHost.isEmpty())return null;
        var matching=current.stream().filter(c->c.endpoint().host().equals(pairedHost)).toList();
        return matching.size()==1?matching.get(0):null;
    }

    static boolean serialService(String service,String serial){
        if(serial==null||serial.isBlank()||!serial.matches("[A-Za-z0-9._-]+"))return false;
        String prefix="adb-"+serial;
        return service.equals(prefix)||service.startsWith(prefix+"-");
    }
    /** Cached endpoints are only used after explicit Install and with a verified
     * serial guard. A cached address never substitutes for device identification. */
    static Candidate savedEndpoint(String host,int port,String service,String serial){
        if(serial==null||serial.isBlank())return null;
        try{return new Candidate(service==null?"":service,new TransferCore.Endpoint(host,port));}
        catch(IllegalArgumentException e){return null;}
    }
    static final int MAX_CONNECTION_ATTEMPTS=3;
    /** Retry only a pre-transfer connection/identification failure. Never retry
     * authentication, wrong-device, transfer or installation errors. */
    static boolean reconnectAllowed(int attempts,boolean connecting,boolean cancelled,boolean installStarted,Throwable error){
        if(attempts<1||attempts>=MAX_CONNECTION_ATTEMPTS||!connecting||cancelled||installStarted||error==null)return false;
        if(!(error instanceof java.io.IOException))return false;
        for(Throwable e=error;e!=null;e=e.getCause()){
            String name=e.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            String message=Objects.toString(e.getMessage(),"").toLowerCase(Locale.ROOT);
            if(name.contains("auth")||name.contains("pair")||name.contains("ssl")||name.contains("identityrejected")||
                message.contains("unauthor")||message.contains("authentication")||message.contains("pairing")||
                e instanceof java.io.InterruptedIOException && !(e instanceof java.net.SocketTimeoutException))return false;
        }
        return true;
    }
    /** An endpoint already tried should not beat a newly discovered one. A
     * single delayed same-endpoint retry is useful when the watch wakes up. */
    static Candidate freshCandidate(List<Candidate> current,Candidate manual,String service,String host,boolean permitHost,String serial,Map<TransferCore.Endpoint,Integer> attempts,boolean allowSame){
        if(manual!=null){
            Candidate selected=select(current,manual,service,host,permitHost,serial);
            return selected!=null&&attempts.getOrDefault(selected.endpoint(),0)<(allowSame?2:1)?selected:null;
        }
        var fresh=current.stream().filter(c->!attempts.containsKey(c.endpoint())).toList();
        Candidate chosen=select(fresh,null,service,host,permitHost,serial);
        if(chosen!=null||!allowSame)return chosen;
        return select(current.stream().filter(c->attempts.getOrDefault(c.endpoint(),0)<2).toList(),null,service,host,permitHost,serial);
    }
    static boolean identityMatches(String expectedModel, String expectedSerial, String actualModel, String actualSerial) {
        if(actualModel==null||actualModel.isBlank())return false;
        if(expectedModel!=null&&!expectedModel.isBlank()&&!expectedModel.equals(actualModel))return false;
        return expectedSerial==null||expectedSerial.isBlank()||expectedSerial.equals(actualSerial);
    }
    static String cancelledMessage(boolean installStarted) {
        return installStarted ? "Installation may have started. Check the watch before retrying."
                : "Stopped. No installation was started.";
    }
}
