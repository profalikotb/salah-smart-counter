#!/usr/bin/env python3
"""Single source of truth for UI strings -> iOS Localizable.strings + Android strings.xml (en + ar).
Run:  python3 tools/gen_strings.py
"""
import os
from xml.sax.saxutils import escape

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

S = {
 "app_title": ("Salah Smart Counter", "عداد الركعات والسجدات الذكي"),
 "tab_pray": ("Pray", "الصلاة"),
 "calibrate": ("Calibrate", "معايرة الحركة"),
 "history": ("Prayer History", "سجل الصلوات"),
 "settings": ("Settings", "الإعدادات"),
 "rakah_count": ("Rak‘ahs", "عدد الركعات"),
 "calibrated_yes": ("Personal calibration active", "المعايرة الشخصية مفعّلة"),
 "calibrated_no": ("Not calibrated — default angles (less accurate)", "بدون معايرة — زوايا افتراضية (دقة أقل)"),
 "start_prayer": ("Start Prayer — بدء الصلاة", "بدء الصلاة — Start Prayer"),
 "start_hint": ("Tap Start, put the phone in your pocket, and stand still for 2 seconds before Takbir. Do not press the side/power button.",
                "اضغط بدء، ضع الهاتف في جيبك، وقف ثابتًا ثانيتين قبل التكبير. لا تضغط زر القفل الجانبي."),
 "current_prayer": ("Current prayer", "الصلاة الحالية"),
 "rakah": ("Rak‘ah", "الركعة"),
 "sujood": ("Sujood", "السجدات"),
 "posture": ("Posture", "الوضع"),
 "prayer_complete": ("Expected rak‘ahs reached", "اكتمل العدد المتوقع من الركعات"),
 "pocket_hint": ("Pocket mode: the screen turns off by itself in your pocket.", "وضع الجيب: تنطفئ الشاشة تلقائيًا داخل الجيب."),
 "anchor_hint": ("Stand still… capturing standing reference", "قف ثابتًا… جارٍ تسجيل وضع القيام المرجعي"),
 "reset": ("Reset", "إعادة الضبط"),
 "stop": ("Stop — إنهاء الصلاة", "إنهاء الصلاة — Stop"),
 "reset_confirm": ("Discard this count and start again?", "حذف هذا العد والبدء من جديد؟"),
 "confidence": ("Detection confidence", "ثقة الاكتشاف"),
 "prayer": ("Prayer", "الصلاة"),
 "detected_rakahs": ("Detected rak‘ahs", "الركعات المكتشفة"),
 "detected_sujood": ("Detected sujood", "السجدات المكتشفة"),
 "sahw_detected": ("Sujood as-sahw pairs", "سجود السهو"),
 "tilawah_detected": ("Single sujood (tilawah?)", "سجدة منفردة (تلاوة؟)"),
 "reliability": ("Detection reliability", "موثوقية الاكتشاف"),
 "duration": ("Duration", "المدة"),
 "warnings": ("Detection warnings", "تنبيهات الاكتشاف"),
 "correction": ("Correct the totals if needed", "تصحيح العدد عند الحاجة"),
 "not_validity": ("This app is a counting aid only. It never judges whether a prayer is valid.",
                  "التطبيق أداة مساعدة للعد فقط، ولا يحكم بصحة الصلاة أو بطلانها."),
 "notes": ("Notes (optional)", "ملاحظات (اختياري)"),
 "prayer_summary": ("Prayer summary", "ملخص الصلاة"),
 "discard": ("Discard", "تجاهل"),
 "save": ("Save", "حفظ"),
 "pocket_position": ("Pocket position", "موضع الهاتف"),
 "last_calibration": ("Last calibration", "آخر معايرة"),
 "delete": ("Delete", "حذف"),
 "cal_intro": ("Put the phone in the pocket you pray with. Follow the vibrations: each step gives you a few seconds to move, then one vibration means HOLD STILL for 4 seconds, and a strong vibration means done.",
               "ضع الهاتف في الجيب الذي تصلي به. اتبع الاهتزازات: لكل خطوة ثوانٍ للانتقال، ثم اهتزازة تعني اثبت 4 ثوانٍ، واهتزازة قوية تعني انتهت الخطوة."),
 "cal_start": ("Start calibration", "بدء المعايرة"),
 "cal_prepare": ("Move into position…", "انتقل إلى الوضع…"),
 "cal_hold": ("Hold still", "اثبت"),
 "cancel": ("Cancel", "إلغاء"),
 "cal_step_stand": ("Qiyam — stand", "القيام"),
 "cal_step_ruku": ("Ruku‘ — bow", "الركوع"),
 "cal_step_sujood": ("Sujood — prostrate", "السجود"),
 "cal_step_sit": ("Jalsah — sit", "الجلوس"),
 "cal_fail_moving": ("Too much movement during a hold step. Please retry and stay still after the vibration.",
                     "حركة زائدة أثناء خطوة الثبات. أعد المحاولة واثبت بعد الاهتزاز."),
 "cal_quality_good": ("Calibration quality: Good", "جودة المعايرة: جيدة"),
 "cal_quality_fair": ("Calibration quality: Fair — sequence logic will assist", "جودة المعايرة: مقبولة — منطق التسلسل سيساعد"),
 "cal_quality_poor": ("Calibration quality: Poor — this pocket barely moves with your body. Try a tighter pocket.",
                      "جودة المعايرة: ضعيفة — الجيب لا يتبع حركة الجسم. جرّب جيبًا أضيق."),
 "sep_stand_sujood": ("Standing ↔ sujood separation", "الفرق بين القيام والسجود"),
 "sep_sujood_sit": ("Sujood ↔ sitting separation", "الفرق بين السجود والجلوس"),
 "ruku_detectable": ("Ruku‘ is detectable in this pocket", "الركوع قابل للاكتشاف في هذا الجيب"),
 "ruku_not_detectable": ("Ruku‘ is not separable here (normal for trouser pockets) — counting uses sujood + sitting",
                         "الركوع غير مميَّز هنا (طبيعي لجيب البنطال) — العد يعتمد على السجود والجلوس"),
 "retry": ("Retry", "إعادة"),
 "history_empty": ("No prayers recorded yet.", "لا توجد صلوات مسجلة بعد."),
 "share_trace": ("Share sensor trace", "مشاركة تسجيل الحساسات"),
 "haptics": ("Vibrate at each completed rak‘ah", "اهتزاز عند كل ركعة مكتملة"),
 "haptics_footer": ("Off by default. Nothing else ever vibrates or sounds during prayer.", "مغلق افتراضيًا. لا يصدر أي صوت أو اهتزاز آخر أثناء الصلاة."),
 "motion_tolerance": ("Motion tolerance", "تحمّل الحركة"),
 "motion_tolerance_footer": ("Raise it if you sway while standing and postures are missed; lower it if movements are merged.",
                             "ارفعه إذا كنت تتمايل أثناء القيام وتُفقد بعض الأوضاع، واخفضه إذا اندمجت الحركات."),
 "record_traces": ("Record sensor traces (for tuning)", "تسجيل بيانات الحساسات (للمعايرة الدقيقة)"),
 "traces_footer": ("Saves raw motion data of each prayer on this device so accuracy can be measured and thresholds tuned. Shared only if you tap Share.",
                   "يحفظ بيانات الحركة الخام لكل صلاة على الجهاز لقياس الدقة وضبط العتبات. لا تُشارك إلا إذا ضغطت مشاركة."),
 "about_limits": ("How it works & limits", "طريقة العمل والقيود"),
 "limits_ios": ("iPhone: the app must stay open. Pocket mode turns the screen off with the proximity sensor while counting continues. Pressing the side button suspends the app and counting stops — this is an iOS rule, not a bug.",
                "آيفون: يجب أن يبقى التطبيق مفتوحًا. وضع الجيب يطفئ الشاشة بحساس القرب مع استمرار العد. الضغط على الزر الجانبي يوقف التطبيق ويتوقف العد — هذا قيد من iOS وليس خطأ."),
 "limits_android": ("Android: counting runs in a foreground service with a persistent notification, so you may lock the screen. Some brands (Xiaomi, Huawei, Oppo…) kill background apps — allow \"No restrictions\" battery mode for this app.",
                    "أندرويد: يعمل العد في خدمة أمامية مع إشعار دائم، لذا يمكنك قفل الشاشة. بعض الشركات (شاومي، هواوي، أوبو…) تُغلق التطبيقات — اختر وضع البطارية «بلا قيود» لهذا التطبيق."),
 "privacy_note": ("All data stays on this device. No account, no internet, no ads.", "كل البيانات تبقى على جهازك. بلا حساب، بلا إنترنت، بلا إعلانات."),
 "profile_rightThigh": ("Right trouser pocket", "جيب البنطال الأيمن"),
 "profile_leftThigh": ("Left trouser pocket", "جيب البنطال الأيسر"),
 "profile_shirt": ("Shirt / chest pocket", "جيب القميص / الصدر"),
 "profile_loose": ("Loose clothing (jalabiya / thobe)", "ملابس واسعة (جلابية / ثوب)"),
 "profile_rightThigh_note": ("Best option. A snug front pocket follows the thigh: standing, sujood and sitting are distinct; ruku‘ is not.",
                             "الخيار الأفضل. الجيب الأمامي الضيق يتبع الفخذ: القيام والسجود والجلوس مميزة، أما الركوع فلا."),
 "profile_leftThigh_note": ("Same as right pocket. Calibrate each side separately.", "مثل الجيب الأيمن. عاير كل جانب على حدة."),
 "profile_shirt_note": ("Follows the torso: ruku‘ and sujood are clear, sitting looks like standing. Risk: the phone may slip out in sujood.",
                        "يتبع الجذع: الركوع والسجود واضحان، والجلوس يشبه القيام. تحذير: قد ينزلق الهاتف أثناء السجود."),
 "profile_loose_note": ("A phone swinging in a loose pocket does not follow the body reliably. Expect lower accuracy; a smartwatch is better here.",
                        "الهاتف المتأرجح في جيب واسع لا يتبع الجسم بدقة. توقع دقة أقل؛ الساعة الذكية أفضل هنا."),
 "posture_calibrating": ("Stand still…", "قف ثابتًا…"),
 "posture_transition": ("Moving", "انتقال"),
 "posture_qiyam": ("Qiyam", "القيام"),
 "posture_ruku": ("Ruku‘", "الركوع"),
 "posture_sujood": ("Sujood", "السجود"),
 "posture_jalsah": ("Jalsah", "الجلسة"),
 "posture_tashahhud": ("Tashahhud", "التشهد"),
 "warn_calibrationMismatch": ("Phone sits differently than at calibration — default angles were used.", "وضع الهاتف مختلف عن وقت المعايرة — استُخدمت الزوايا الافتراضية."),
 "warn_longSujood": ("A very long sujood was detected.", "تم اكتشاف سجود طويل جدًا."),
 "warn_noJalsah": ("Two sujood without a detected sitting in between.", "سجدتان دون اكتشاف جلسة بينهما."),
 "warn_overTarget": ("More rak‘ahs detected than expected.", "اكتُشف عدد ركعات أكثر من المتوقع."),
 "warn_noAnchor": ("No still standing period was found — nothing could be counted.", "لم تُكتشف فترة قيام ثابتة — تعذّر العد."),
 "warn_unpairedSujood": ("A single sujood was not followed by a second one.", "سجدة واحدة لم تتبعها سجدة ثانية."),
 "warn_targetMismatch": ("Detected rak‘ahs differ from the expected number — please verify.", "عدد الركعات المكتشفة يختلف عن المتوقع — يُرجى التحقق."),
 "warn_interrupted": ("Counting was interrupted (screen locked / app left). Totals may be incomplete.", "انقطع العد (قُفلت الشاشة أو خرجت من التطبيق). قد يكون العدد ناقصًا."),
 # Android-only
 "notif_channel": ("Prayer counting", "عدّ الصلاة"),
 "notif_title": ("Counting prayer", "جارٍ عدّ الصلاة"),
 "notif_text": ("Rak‘ah %1$s of %2$s · Sujood %3$s", "الركعة %1$s من %2$s · السجدات %3$s"),  # %s (not %d) keeps 0-9 digits in Arabic
 "battery_settings": ("Battery settings", "إعدادات البطارية"),
 "share": ("Share", "مشاركة"),
 "export_csv": ("Export CSV", "تصدير CSV"),
}

def ios_escape(s):
    return s.replace("\\", "\\\\").replace('"', '\\"')

def ios_val(s):  # Android positional %1$d -> iOS %1$d works too; keep
    return s

def write_ios(lang, idx):
    d = os.path.join(ROOT, "ios", "SalahCounter", "Resources", f"{lang}.lproj")
    os.makedirs(d, exist_ok=True)
    with open(os.path.join(d, "Localizable.strings"), "w", encoding="utf-8") as f:
        for k, v in S.items():
            f.write(f'"{k}" = "{ios_escape(ios_val(v[idx]))}";\n')

def android_escape(s):
    s = escape(s).replace("'", "\\'").replace('"', '\\"')
    if s.startswith("@") or s.startswith("?"):
        s = "\\" + s
    return s

def write_android(folder, idx):
    d = os.path.join(ROOT, "android", "app", "src", "main", "res", folder)
    os.makedirs(d, exist_ok=True)
    with open(os.path.join(d, "strings.xml"), "w", encoding="utf-8") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n')
        for k, v in S.items():
            fmt = ' formatted="true"' if "%1$" in v[idx] else ''
            f.write(f'    <string name="{k}"{fmt}>{android_escape(v[idx])}</string>\n')
        f.write('</resources>\n')

write_ios("en", 0); write_ios("ar", 1)
write_android("values", 0); write_android("values-ar", 1)
print(f"{len(S)} strings written for iOS + Android (en, ar)")
