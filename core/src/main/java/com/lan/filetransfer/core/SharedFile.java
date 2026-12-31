package com.lan.filetransfer.core;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Immutable persisted identity; location is never returned to the browser. */
public final class SharedFile {
    public enum Source { SAF, RECEIVED }
    public final String id, displayName, mimeType, location;
    public final long size, addedTime, lastModified;
    public final Source source;
    public SharedFile(String id, String name, long size, String mime, Source source, String location, long added, long modified) {
        this.id = id; this.displayName = name; this.size = size; this.mimeType = mime;
        this.source = source; this.location = location; this.addedTime = added; this.lastModified = modified;
    }
    public static String newId() { return UUID.randomUUID().toString(); }
    public boolean canModify() { return source == Source.RECEIVED; }
    public Map<String,Object> json(boolean available) {
        Map<String,Object> m = new LinkedHashMap<>();
        m.put("id", id); m.put("displayName", displayName); m.put("size", size); m.put("mimeType", mimeType);
        m.put("sourceType", source.name());
        m.put("addedTime", addedTime); m.put("lastModified", lastModified);
        m.put("available", available); m.put("canModify", canModify()); return m;
    }
}
