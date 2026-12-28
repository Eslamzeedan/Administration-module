package com.eupegypt.administration.pilot;

import java.util.Locale;

final class ServiceSearch {
    static String normalize(String value){
        return value.toLowerCase(Locale.ROOT).replaceAll("[أإآٱ]","ا")
            .replace('ة','ه').replace('ى','ي').replaceAll("[ـً-ْٰ]","")
            .replaceAll("\\s+"," ").trim();
    }
    static String aliases(String name){
        switch(name){
            case "ADM Trip":return "طلب سيارة عربية مشوار سيارة رحلة رحلات نقل car ride vehicle request";
            case "ADM Service Request":return "طلب مندوب مشوار اداري مناديب مأمورية errands runner";
            case "ADM Meeting Booking":return "حجز قاعة اجتماع قاعات حجز غرفة اجتماعات room reservation";
            case "ADM Supply Request":return "طلب مستلزمات ادوات مكتبية مخزن صرف stationery supplies";
            case "ADM Facility Ticket":return "بلاغ عطل صيانة مرافق facilities repair";
            case "ADM Errand Costs":return "تقرير مشاوير مناديب كريم مصاريف مصروفات تكلفة careem cost errands report";
            default:return "";
        }
    }
    static boolean matches(String name,String words,String term){
        if(term.isEmpty())return true;
        String index=normalize(words+" "+aliases(name));
        for(String part:term.split(" "))if(!index.contains(part))return false;
        return true;
    }
}
