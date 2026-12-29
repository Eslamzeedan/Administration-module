package com.eupegypt.administration.stage;

import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.view.View;
import java.util.Locale;

/** Language belongs to the device installation and survives account sign-out. */
public final class Lang extends Application {
    private static volatile Context application;
    private static volatile Resources strings;
    @Override public void onCreate(){super.onCreate();application=this;refresh();}
    static Context app(){return application;}
    private static String code(Context c){return c.getSharedPreferences("display",0).getString("language","ar");}
    static String code(){return code(application);}
    static boolean arabic(){return "ar".equals(code());}
    static int direction(){return arabic()?View.LAYOUT_DIRECTION_RTL:View.LAYOUT_DIRECTION_LTR;}
    static Context wrap(Context c){
        Configuration config=new Configuration(c.getResources().getConfiguration());
        Locale locale=Locale.forLanguageTag(code(c));
        config.setLocale(locale);config.setLayoutDirection(locale);return c.createConfigurationContext(config);
    }
    private static void refresh(){strings=wrap(application).getResources();}
    static void toggle(){
        application.getSharedPreferences("display",0).edit().putString("language",arabic()?"en":"ar").apply();refresh();
    }
    static String s(int resource){return strings.getString(resource);}
    static String systemLabel(String value){
        switch(value){
            case "Car request awaiting approval":return Work.t("طلب سيارة بانتظار الموافقة",value);
            case "A trip was assigned to you":return Work.t("تم إسناد رحلة إليك",value);
            case "Car request approved":return Work.t("تمت الموافقة على طلب السيارة",value);
            case "Car request rejected":return Work.t("تم رفض طلب السيارة",value);
            case "Supply request approved":return Work.t("تمت الموافقة على طلب المستلزمات",value);
            case "Supply request rejected":return Work.t("تم رفض طلب المستلزمات",value);
            case "Car request cancelled":return Work.t("تم إلغاء طلب السيارة",value);
            case "Supply request awaiting approval":return Work.t("طلب مستلزمات بانتظار الموافقة",value);
            case "Supply request awaiting issue":return Work.t("طلب مستلزمات بانتظار الصرف",value);
            case "Supplies issued":return Work.t("تم صرف المستلزمات",value);
            case "Service request awaiting approval":return Work.t("طلب خدمة بانتظار الموافقة",value);
            case "Service request awaiting assignment":return Work.t("طلب خدمة بانتظار الإسناد",value);
            case "Service request approved":return Work.t("تمت الموافقة على طلب الخدمة",value);
            case "Service request rejected":return Work.t("تم رفض طلب الخدمة",value);
            case "A service request was assigned to you":return Work.t("تم إسناد طلب خدمة إليك",value);
            case "Service request completed":return Work.t("اكتمل طلب الخدمة",value);
            case "Service request overdue":return Work.t("طلب خدمة تجاوز الموعد المحدد",value);
            case "الطلبات والموافقات": return s(R.string.ui_requests_and_approvals);
            case "الأسطول والنقل": return s(R.string.ui_fleet_and_transport);
            case "الاجتماعات والحجوزات": return s(R.string.ui_meetings_and_bookings);
            case "المخازن والعهد": return s(R.string.ui_inventory_and_custody);
            case "المرافق والتشغيل": return s(R.string.ui_facilities_and_operations);
            case "الإعدادات وسير العمل": return s(R.string.ui_settings_and_workflows);
            case "التقارير": return s(R.string.ui_reports);
            case "لوحات الإدارة": return s(R.string.ui_dashboards);
            case "خدمات إضافية": return s(R.string.ui_more_services);
            case "مشوار مندوب بانتظار موافقتك": return s(R.string.ui_an_errand_is_waiting_for_your_approval);
            case "تمت الموافقة على مشوار المندوب": return s(R.string.ui_your_errand_was_approved);
            case "تم رفض مشوار المندوب": return s(R.string.ui_your_errand_was_rejected);
            case "مشوار مندوب بانتظار الإسناد": return Work.t(value,"An errand is waiting for a runner");
            case "اكتمل مشوار المندوب وينتظر التحقق": return Work.t(value,"A completed errand is waiting for your verification");
            case "اكتمل مشوار المندوب": return Work.t(value,"Your errand was completed");
            case "تم إغلاق مشوار المندوب": return Work.t(value,"Your errand was closed");
            case "تم نقل المشوار إلى مندوب آخر": return Work.t(value,"The errand was handed to another runner");
            case "تم إلغاء مشوار المندوب": return Work.t(value,"An errand was cancelled");
            default:return value;
        }
    }
}
