package com.lan.filetransfer.core;

/** Pure lifecycle policy, independent of Android callbacks and persisted running flags. */
public final class ServicePolicy {
    public enum State { STOPPED, STARTING, WAITING_NETWORK, RUNNING, RECOVERING, ERROR }
    private ServicePolicy(){}
    public static State evaluate(boolean userEnabled,boolean network,boolean bound,boolean recovering){
        if(!userEnabled)return State.STOPPED;
        if(!network)return State.WAITING_NETWORK;
        if(bound)return State.RUNNING;
        return recovering?State.RECOVERING:State.STARTING;
    }
    public static boolean automaticLaunchAllowed(boolean explicitlyStopped){return !explicitlyStopped;}
    public static boolean holdLocks(boolean userEnabled,boolean network,boolean continuous,int active){return userEnabled&&network&&(continuous||active>0);}
}
