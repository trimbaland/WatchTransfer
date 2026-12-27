package com.watchtransfer.app;

import android.content.SharedPreferences;
import java.io.IOException;

/** Persist before transfer begins. Clear only after a conclusive result or explicit dismissal.
 * One synchronous write on the worker is intentional: process death cannot lose an in-flight install. */
final class InstallJournal {
    static PendingInstall read(SharedPreferences p){
        if(!p.contains("pending_pkg"))return null;
        try{
            return new PendingInstall(p.getString("pending_pkg",""),p.getLong("pending_code",-1),
                p.getString("pending_file",""),p.getString("pending_label",""),p.getString("pending_version",""),
                p.getString("pending_model",""),p.getString("pending_serial",""),p.getString("pending_service",""),
                new TransferCore.Endpoint(p.getString("pending_host",""),p.getInt("pending_port",0)));
        }catch(RuntimeException e){return null;}
    }
    static void write(SharedPreferences p,PendingInstall record)throws IOException{
        if(!p.edit().putString("pending_pkg",record.pkg()).putLong("pending_code",record.versionCode())
            .putString("pending_file",record.fileName()).putString("pending_label",record.label()).putString("pending_version",record.version())
            .putString("pending_model",record.model()).putString("pending_serial",record.serial()).putString("pending_service",record.service())
            .putString("pending_host",record.endpoint().host()).putInt("pending_port",record.endpoint().port()).commit())
            throw new IOException("Could not save install recovery information. Nothing was sent.");
    }
    static SharedPreferences.Editor clear(SharedPreferences.Editor e){
        return e.remove("pending_pkg").remove("pending_code").remove("pending_file").remove("pending_label").remove("pending_version")
            .remove("pending_model").remove("pending_serial").remove("pending_service").remove("pending_host").remove("pending_port");
    }
}
