package com.watchtransfer.app;

import java.util.*;

/** Pure workflow rules, independent of Android and the ADB implementation. */
final class WatchFlow {
    enum Action {
        PAIR("Pair my watch"), CHOOSE("Choose APK"), FIND("Find my watch"),
        INSTALL("Install on watch"), BUSY("Working…");
        final String label; Action(String label){this.label=label;}
    }
    record Candidate(String service, TransferCore.Endpoint endpoint) {
        Candidate { Objects.requireNonNull(service); Objects.requireNonNull(endpoint); }
    }
    static Action next(boolean busy, boolean paired, boolean apkReady, boolean targetReady) {
        if(busy)return Action.BUSY;
        if(!paired)return Action.PAIR;
        if(!apkReady)return Action.CHOOSE;
        if(!targetReady)return Action.FIND;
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
        if(!permitHostFallback||pairedHost==null||pairedHost.isEmpty())return null;
        var matching=current.stream().filter(c->c.endpoint().host().equals(pairedHost)).toList();
        return matching.size()==1?matching.get(0):null;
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
