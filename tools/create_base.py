from pathlib import Path
files={
'settings.gradle':'''pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS); repositories { google(); mavenCentral() } }
rootProject.name = 'LanFileTransfer'
include ':core', ':app'
''',
'build.gradle':'''plugins { id 'com.android.application' version '8.9.2' apply false }
''',
'gradle.properties':'''org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8 -XX:ActiveProcessorCount=2
org.gradle.workers.max=2
org.gradle.parallel=false
android.useAndroidX=true
android.nonTransitiveRClass=true
android.overridePathCheck=true
''',
'core/build.gradle':'''plugins { id 'java-library' }
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
dependencies { testImplementation 'junit:junit:4.13.2' }
test { maxParallelForks = 1; maxHeapSize = '256m'; testLogging { events 'passed', 'skipped', 'failed' } }
''',
'app/build.gradle':'''plugins { id 'com.android.application' }
def candidateFile = rootProject.file('candidate-version.properties')
def v = new Properties()
v.load(candidateFile.newInputStream())
android {
    namespace 'com.lan.filetransfer'
    compileSdk 35
    defaultConfig {
        applicationId 'com.lan.filetransfer'
        minSdk 26
        targetSdk 35
        versionCode v.getProperty('versionCode').toInteger()
        versionName v.getProperty('versionName')
        testInstrumentationRunner 'android.test.InstrumentationTestRunner'
    }
    compileOptions { sourceCompatibility JavaVersion.VERSION_11; targetCompatibility JavaVersion.VERSION_11 }
    buildFeatures { buildConfig true }
    lint { abortOnError true; checkReleaseBuilds true }
}
dependencies {
    implementation project(':core')
    implementation 'androidx.recyclerview:recyclerview:1.4.0'
    implementation 'com.google.zxing:core:3.5.3'
}
''',
'candidate-version.properties':'''# Candidate only; authoritative release_version.json is committed by tools/release.ps1 after gates.
versionName=1.0
versionCode=10
''',
'.gitignore':'''/.gradle/
/**/build/
/local.properties
/artifacts/runtime/
*.hprof
/.idea/
''',
'core/src/main/java/com/lan/filetransfer/core/ApiException.java':'''package com.lan.filetransfer.core;

import java.io.IOException;

/** An expected protocol or storage failure with a safe user-facing message. */
public final class ApiException extends IOException {
    public final int status;
    public final String code;
    public ApiException(int status, String code, String message) {
        super(message); this.status = status; this.code = code;
    }
}
''',
'core/src/main/java/com/lan/filetransfer/core/FileNames.java':'''package com.lan.filetransfer.core;

import java.io.File;
import java.io.IOException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

/** Portable names and canonical confinement; never accepts a caller-supplied path. */
public final class FileNames {
    private FileNames() { }
    public static String clean(String input) {
        String value = Normalizer.normalize(input == null ? "" : input, Normalizer.Form.NFC)
                .replaceAll("[\\\\\\\\/:*?\\\"<>|\\\\p{Cntrl}]", "_").trim();
        value = value.replaceAll("^[. ]+|[. ]+$", "");
        if (value.isEmpty()) value = "未命名文件";
        if (value.matches("(?i)(CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9])(\\\\..*)?")) value = "_" + value;
        // Bound by UTF-8 bytes rather than UTF-16 units; do not split emoji surrogate pairs.
        while (value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 180) {
            value = value.substring(0, value.offsetByCodePoints(value.length(), -1));
        }
        if (value.toLowerCase(Locale.ROOT).endsWith(".part")) value += ".file";
        return value;
    }
    public static String numbered(String name, int n) {
        if (n == 0) return name;
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) + "(" + n + ")" + name.substring(dot) : name + "(" + n + ")";
    }
    public static String unique(String name, Set<String> used) {
        String base = clean(name);
        for (int n = 0; n < 100000; n++) { String s = numbered(base, n); if (!used.contains(s)) return s; }
        throw new IllegalStateException("同名文件过多");
    }
    public static File confined(File root, String leaf) throws IOException {
        if (leaf == null || leaf.isEmpty() || leaf.equals(".") || leaf.equals("..")
                || leaf.contains("/") || leaf.contains("\\\\") || leaf.contains("%") || new File(leaf).isAbsolute()) {
            throw new ApiException(400, "INVALID_PATH", "不允许使用路径或目录穿越");
        }
        File canonicalRoot = root.getCanonicalFile();
        File candidate = new File(canonicalRoot, leaf);
        if (!candidate.getCanonicalFile().getParentFile().equals(canonicalRoot)
                || java.nio.file.Files.isSymbolicLink(candidate.toPath())) {
            throw new ApiException(403, "PATH_ESCAPE", "拒绝访问共享目录之外的文件");
        }
        return candidate;
    }
    public static String size(long bytes) {
        if (bytes < 0) return "未知大小";
        if (bytes < 1024) return bytes + " B";
        double n = bytes; String[] units = {"B", "KB", "MB", "GB", "TB", "PB"}; int i = 0;
        while (n >= 1024 && i < units.length - 1) { n /= 1024; i++; }
        return String.format(Locale.ROOT, "%.1f %s", n, units[i]);
    }
}
''',
'core/src/main/java/com/lan/filetransfer/core/ByteRange.java':'''package com.lan.filetransfer.core;

/** Strict single HTTP byte range, including suffix and open-ended requests. */
public final class ByteRange {
    public final long start, end, length;
    private ByteRange(long start, long end) { this.start = start; this.end = end; this.length = end - start + 1; }
    public static ByteRange parse(String value, long size) throws ApiException {
        if (value == null) return new ByteRange(0, size - 1);
        try {
            if (size <= 0 || !value.startsWith("bytes=") || value.contains(",")) throw new IllegalArgumentException();
            String[] halves = value.substring(6).split("-", -1);
            if (halves.length != 2 || !halves[0].matches("[0-9]*") || !halves[1].matches("[0-9]*")) throw new IllegalArgumentException();
            long start, end;
            if (halves[0].isEmpty()) {
                long suffix = Long.parseLong(halves[1]); if (suffix <= 0) throw new IllegalArgumentException();
                start = suffix >= size ? 0 : size - suffix; end = size - 1;
            } else {
                start = Long.parseLong(halves[0]);
                end = halves[1].isEmpty() ? size - 1 : Math.min(Long.parseLong(halves[1]), size - 1);
            }
            if (start >= size || start > end) throw new IllegalArgumentException();
            return new ByteRange(start, end);
        } catch (IllegalArgumentException ex) { throw new ApiException(416, "INVALID_RANGE", "请求的下载范围无效"); }
    }
}
''',
'core/src/main/java/com/lan/filetransfer/core/SharedFile.java':'''package com.lan.filetransfer.core;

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
        m.put("sourceType", source.name()); m.put("addedTime", addedTime); m.put("lastModified", lastModified);
        m.put("available", available); m.put("canModify", canModify()); return m;
    }
}
''',
'core/src/main/java/com/lan/filetransfer/core/Json.java':'''package com.lan.filetransfer.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Small bounded JSON codec, limited to API metadata, never used for file contents. */
public final class Json {
    private Json() { }
    public static String stringify(Object value) {
        if (value == null) return "null";
        if (value instanceof Boolean || value instanceof Number) return value.toString();
        if (value instanceof Map) {
            StringBuilder b = new StringBuilder("{");
            for (Map.Entry<?,?> e : ((Map<?,?>)value).entrySet()) { if (b.length() > 1) b.append(','); b.append(quote(e.getKey().toString())).append(':').append(stringify(e.getValue())); }
            return b.append('}').toString();
        }
        if (value instanceof Iterable) {
            StringBuilder b = new StringBuilder("[");
            for (Object x : (Iterable<?>)value) { if (b.length() > 1) b.append(','); b.append(stringify(x)); }
            return b.append(']').toString();
        }
        return quote(value.toString());
    }
    private static String quote(String s) {
        StringBuilder b = new StringBuilder("\\\"");
        for (int i=0;i<s.length();i++) {
            char c=s.charAt(i);
            if (c=='"' || c=='\\\\') b.append('\\\\').append(c);
            else if (c < 32) b.append(String.format(java.util.Locale.ROOT,"\\\\u%04x",(int)c));
            else b.append(c);
        }
        return b.append('"').toString();
    }
    public static Object parse(String text) throws ApiException {
        try { Parser p=new Parser(text); Object v=p.value(0); p.space(); if(p.i!=text.length()) throw new IllegalArgumentException(); return v; }
        catch (RuntimeException e) { throw new ApiException(400,"INVALID_JSON","JSON参数无效"); }
    }
    private static final class Parser {
        final String s; int i;
        Parser(String s) { if(s.length()>131072) throw new IllegalArgumentException(); this.s=s; }
        void space() { while(i<s.length() && Character.isWhitespace(s.charAt(i)))i++; }
        char take() { return s.charAt(i++); }
        Object value(int depth) {
            if(depth>16)throw new IllegalArgumentException(); space(); char c=s.charAt(i);
            if(c=='"')return string();
            if(c=='{') { i++; Map<String,Object> m=new LinkedHashMap<>(); space(); if(s.charAt(i)=='}'){i++;return m;}
                do { space(); String key=string(); space(); if(take()!=':')throw new IllegalArgumentException(); Object v=value(depth+1); if(m.containsKey(key))throw new IllegalArgumentException();m.put(key,v);space();c=take(); }while(c==',');
                if(c!='}')throw new IllegalArgumentException();return m;
            }
            if(c=='[') { i++;List<Object> a=new ArrayList<>();space();if(s.charAt(i)==']'){i++;return a;} do{a.add(value(depth+1));space();c=take();}while(c==',');if(c!=']')throw new IllegalArgumentException();return a; }
            for(String word:new String[]{"true","false","null"})if(s.startsWith(word,i)){i+=word.length();return word.equals("null")?null:Boolean.valueOf(word);}
            int start=i;while(i<s.length()&&"-0123456789.eE+".indexOf(s.charAt(i))>=0)i++;
            String number=s.substring(start,i);if(!number.matches("-?(0|[1-9][0-9]*)(\\\\.[0-9]+)?([eE][+-]?[0-9]+)?"))throw new IllegalArgumentException();return Double.valueOf(number);
        }
        String string() {
            if(take()!='"')throw new IllegalArgumentException();StringBuilder b=new StringBuilder();
            while(true){char c=take();if(c=='"')return b.toString();if(c<32)throw new IllegalArgumentException();
                if(c=='\\\\'){c=take();switch(c){case '"':case '\\\\':case '/':b.append(c);break;case 'b':b.append('\\b');break;case 'f':b.append('\\f');break;case 'n':b.append('\\n');break;case 'r':b.append('\\r');break;case 't':b.append('\\t');break;case 'u':b.append((char)Integer.parseInt(s.substring(i,i+4),16));i+=4;break;default:throw new IllegalArgumentException();}}
                else b.append(c);
            }
        }
    }
}
'''
}
for name,text in files.items():
 p=Path(name);p.parent.mkdir(parents=True,exist_ok=True);p.write_text(text,encoding='utf-8')
print('Created',len(files),'files')
