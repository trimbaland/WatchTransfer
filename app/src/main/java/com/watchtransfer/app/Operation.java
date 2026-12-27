package com.watchtransfer.app;

import java.io.InterruptedIOException;
import java.util.concurrent.atomic.AtomicBoolean;

/** One operation, one cancellation token. Never reuse a token for a later job. */
final class Operation {
    private final AtomicBoolean cancelled=new AtomicBoolean();
    private boolean installStarted;
    volatile Thread worker;
    volatile long lastActivity;
    int postedPercent=-2;
    String postedStage="";
    Operation(long now){lastActivity=now;}
    synchronized boolean cancel(){return cancelled.compareAndSet(false,true);}
    boolean cancelled(){return cancelled.get();}
    void check() throws InterruptedIOException {
        if(cancelled()||Thread.currentThread().isInterrupted())throw new InterruptedIOException("Cancelled");
    }
    synchronized void startInstall() throws InterruptedIOException {
        check();installStarted=true;
    }
    synchronized boolean installStarted(){return installStarted;}
}
