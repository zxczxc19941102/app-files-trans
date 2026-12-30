package com.lan.filetransfer.core.discovery;

import java.util.*;

/** Conservative market-name inference; it never fabricates a certification model. */
public final class ModelNameResolver {
    public enum Category { PHONE, TABLET, COMPUTER, OTHER }
    public enum Confidence { MODEL_GUESS_EXACT_NAME, MODEL_HINT_PARTIAL_NAME, MODEL_UNKNOWN_CUSTOM_NAME, NOT_APPLICABLE }
    public static final class ModelInfo {
        public final String displayTitle, subtitle, subtypeHint, certModel, matchedKeyword;
        public final Category category; public final Confidence confidence;
        ModelInfo(String title,String subtitle,Category category,Confidence confidence,String subtype,String keyword){this.displayTitle=title;this.subtitle=subtitle;this.category=category;this.confidence=confidence;this.subtypeHint=subtype;this.certModel=null;this.matchedKeyword=keyword;}
    }
    private static final List<String> MODELS;
    static {
        List<String> m=new ArrayList<>();
        addSeries(m,"HUAWEI Mate ",new String[]{"80","80 Pro","80 Pro Max","70 Air","70","70 Pro","70 Pro+","70 RS","60","60 Pro","60 RS","60E","X6","X5","50","50 Pro","50E","40","40 Pro","40 Pro+","40 RS","30","30 Pro","30 RS","20","20 Pro","20 X","20 RS","X3","X2","X","XS","XT","Pocket 2","Pocket S"});
        addSeries(m,"HUAWEI Pura ",new String[]{"80","80 Pro","80 Pro+","70","70 Pro","70 Pro+","70 Ultra","70 Art","60","60 Pro","50","50 Pro"});
        addSeries(m,"HUAWEI nova ",new String[]{"14","14 Pro","14 Ultra","13","13 Pro","13 Ultra","12","12 Pro","12 Ultra","11","11 Pro","10","10 Pro","9","9 Pro","8","8 Pro"});
        addSeries(m,"HUAWEI Enjoy ",new String[]{"80","80 Pro","70","70 Pro","60","60 Pro"});
        addSeries(m,"HUAWEI MatePad Pro ",new String[]{"13.2","12.2","11","13.2 2025","12.2 2025","11 2024","10.8"});
        addSeries(m,"HUAWEI MatePad Air ",new String[]{"12","11.5","11 2024"});
        addSeries(m,"HUAWEI MatePad ",new String[]{"12 X","11.5 S 2025","11.5 S","11.5","11","10.4","SE","PaperMatte Edition"});
        addSeries(m,"HONOR ",new String[]{"Magic7 Pro","Magic7","Magic6 Pro","Magic6","Magic5 Pro","Magic5","200 Pro","200","90 Pro","90"});
        MODELS=Collections.unmodifiableList(m);
    }
    private static void addSeries(List<String> out,String prefix,String[] values){for(String value:values)out.add(prefix+value);}
    public ModelInfo resolve(int type,String deviceName,String udid,String extendServiceData) {
        Category category=type==14?Category.PHONE:type==17?Category.TABLET:type==12?Category.COMPUTER:Category.OTHER;
        String name=deviceName==null||deviceName.trim().isEmpty()?"Unknown":deviceName.trim();
        boolean honor=name.toUpperCase(Locale.ROOT).startsWith("HONOR ");String base=category==Category.PHONE?(honor?"\u8363\u8000\u624b\u673a":"\u534e\u4e3a\u624b\u673a"):category==Category.TABLET?(honor?"\u8363\u8000\u5e73\u677f":"\u534e\u4e3a\u5e73\u677f"):category==Category.COMPUTER?"\u7535\u8111/\u5176\u4ed6\u8bbe\u5907":"\u5176\u4ed6\u8bbe\u5907";
        String subtype=category==Category.COMPUTER&&hasOsType2(extendServiceData)?"\u8de8\u54c1\u724c/\u7535\u8111\u517c\u5bb9\u5e7f\u64ad":"";
        if(category!=Category.PHONE&&category!=Category.TABLET)return new ModelInfo(base,subtype.isEmpty()?name:name+" \u00b7 "+subtype,category,Confidence.NOT_APPLICABLE,subtype,null);
        for(String model:MODELS) if(name.equalsIgnoreCase(model))return new ModelInfo(model+"\uff08\u540d\u79f0\u5339\u914d\uff09","\u8bbe\u5907\u540d\uff1a"+name+" \u00b7 \u4f9d\u636e\u9ed8\u8ba4\u8bbe\u5907\u540d\u79f0\u63a8\u6d4b\uff0c\u6539\u8fc7\u540d\u53ef\u80fd\u4e0d\u51c6",category,Confidence.MODEL_GUESS_EXACT_NAME,"",model);
        String lower=name.toLowerCase(Locale.ROOT);String best=null;
        for(String model:MODELS){String keyword=model.replaceFirst("(?i)^HUAWEI\\s+|(?i)^HONOR\\s+","");if(keyword.length()>=4&&lower.contains(keyword.toLowerCase(Locale.ROOT))&&(best==null||keyword.length()>best.length()))best=keyword;}
        if(best!=null)return new ModelInfo(base+"\uff08\u540d\u79f0\u542b\u578b\u53f7\u5173\u952e\u8bcd\uff09","\u8bbe\u5907\u540d\uff1a"+name+" \u00b7 \u5173\u952e\u8bcd\uff1a"+best+"\uff08\u4ec5\u540d\u79f0\u63d0\u793a\uff0c\u975e\u786e\u8ba4\u578b\u53f7\uff09",category,Confidence.MODEL_HINT_PARTIAL_NAME,"",best);
        String suffix=udid==null?"":udid.substring(Math.max(0,udid.length()-4));
        return new ModelInfo(base,name+"\uff08\u81ea\u5b9a\u4e49\u540d\u79f0\uff09"+(suffix.isEmpty()?"":" \u00b7 \u77ed\u7801 "+suffix),category,Confidence.MODEL_UNKNOWN_CUSTOM_NAME,"",null);
    }
    private static boolean hasOsType2(String data){if(data==null)return false;for(String part:data.split(","))if(part.trim().equals("osType:2"))return true;return false;}
    public static List<String> marketNames(){return MODELS;}
}
