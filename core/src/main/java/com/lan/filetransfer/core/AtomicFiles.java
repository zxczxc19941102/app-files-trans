package com.lan.filetransfer.core;

import java.io.*;
import java.nio.file.*;

/** Atomic-only replacement, with bounded backoff for transient Windows file-scanner locks. */
final class AtomicFiles {
    private AtomicFiles(){}
    static void move(File source,File target)throws IOException {
        for(int n=0;;n++){
            try{Files.move(source.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);return;}
            catch(AccessDeniedException e){if(n>=5)throw e;try{Thread.sleep(20L*(n+1));}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new InterruptedIOException("Atomic replacement interrupted");}}
        }
    }
}
