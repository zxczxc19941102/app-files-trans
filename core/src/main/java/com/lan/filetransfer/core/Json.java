package com.lan.filetransfer.core;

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
        StringBuilder b = new StringBuilder("\"");
        for (int i=0;i<s.length();i++) {
            char c=s.charAt(i);
            if (c=='"' || c=='\\') b.append('\\').append(c);
            else if (c < 32) b.append(String.format(java.util.Locale.ROOT,"\\u%04x",(int)c));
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
            String number=s.substring(start,i);if(!number.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?"))throw new IllegalArgumentException();if(number.contains(".")||number.contains("e")||number.contains("E")){double result=Double.parseDouble(number);if(!Double.isFinite(result))throw new IllegalArgumentException();return result;}return Long.valueOf(number);
        }
        String string() {
            if(take()!='"')throw new IllegalArgumentException();StringBuilder b=new StringBuilder();
            while(true){char c=take();if(c=='"')return b.toString();if(c<32)throw new IllegalArgumentException();
                if(c=='\\'){c=take();switch(c){case '"':case '\\':case '/':b.append(c);break;case 'b':b.append('\b');break;case 'f':b.append('\f');break;case 'n':b.append('\n');break;case 'r':b.append('\r');break;case 't':b.append('\t');break;case 'u':b.append((char)Integer.parseInt(s.substring(i,i+4),16));i+=4;break;default:throw new IllegalArgumentException();}}
                else b.append(c);
            }
        }
    }
}
