package com.watchtransfer.app;

import java.util.Objects;

/** Durable metadata for a transfer whose final outcome is not yet known. */
record PendingInstall(String pkg,long versionCode,String fileName,String label,String version,
                      String model,String serial,String service,TransferCore.Endpoint endpoint){
    PendingInstall{
        Objects.requireNonNull(pkg);Objects.requireNonNull(fileName);Objects.requireNonNull(label);
        Objects.requireNonNull(version);Objects.requireNonNull(model);Objects.requireNonNull(serial);Objects.requireNonNull(service);Objects.requireNonNull(endpoint);
        if(!TransferCore.PACKAGE.matcher(pkg).matches()||versionCode<0||model.isBlank()||
           !fileName.matches("watchtransfer-[0-9a-zA-Z_-]+\\.apk"))throw new IllegalArgumentException("Invalid recovery record.");
    }
    boolean matchesFile(String name,String pkg,long versionCode){
        return fileName.equals(name)&&this.pkg.equals(pkg)&&this.versionCode==versionCode;
    }
}
