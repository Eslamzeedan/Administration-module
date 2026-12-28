"""Recognise the area of an errand from its free-text location."""
import re
import unicodedata

import frappe

AREA = "ADM Errand Area"
_LETTERS = str.maketrans({"أ": "ا", "إ": "ا", "آ": "ا", "ٱ": "ا", "ى": "ي", "ة": "ه", "ؤ": "و", "ئ": "ي", "ـ": None,
                          **{chr(0x660 + n): str(n) for n in range(10)}, **{chr(0x6F0 + n): str(n) for n in range(10)}})
# The article, alone or joined to a one-letter word: المعادي, بالمعادي, للمعادي.
_ARTICLE = re.compile(r"^(?:[وف]?[بك]?ال|[وف]?لل)(?=\w{3})")


def words(text):
    """The comparable words of an address: one spelling for each Arabic letter, no marks or punctuation."""
    text = unicodedata.normalize("NFKD", str(text or "").translate(_LETTERS)).lower()
    text = "".join(c for c in text if not unicodedata.combining(c)).translate(_LETTERS)
    return [_ARTICLE.sub("", word) for word in re.findall(r"[^\W_]+", text)]


def enabled_areas():
    """Area names with the word sequences that identify them."""
    return [(row.name, [w for w in map(words, [row.name, *(row.aliases or "").splitlines()]) if w])
            for row in frappe.get_all(AREA, filters={"enabled": 1}, fields=["name", "aliases"],
                                      order_by="name asc", limit_page_length=0)]


def recognise(location, areas):
    """The single area named in the location, or None when it names none or several."""
    text = words(location)
    spans = {(start, start + len(spelling), name)
             for name, spellings in areas for spelling in spellings
             for start in range(len(text) - len(spelling) + 1) if text[start:start + len(spelling)] == spelling}
    # "مدينة نصر" must not also count as a shorter area named inside it.
    kept = {name for start, end, name in spans
            if not any(s <= start and end <= e and e - s > end - start for s, e, _ in spans)}
    return kept.pop() if len(kept) == 1 else None


@frappe.whitelist(methods=["GET"])
def options():
    """Area names for the phone's request form."""
    if not frappe.has_permission("ADM Service Request", "create"):
        return []
    return frappe.get_all(AREA, filters={"enabled": 1}, pluck="name", order_by="name asc", limit_page_length=0)


# A starting list for Greater Cairo. Names shared with banks, people or streets elsewhere
# ("فيصل", "الجيزة") appear only in a form that means the place. Managers own it afterwards; it is never written again.
STARTING_AREAS = {
    "وسط البلد": "وسط القاهرة\nميدان التحرير\nDowntown\nTahrir Square",
    "جاردن سيتي": "Garden City", "الزمالك": "Zamalek", "المهندسين": "Mohandessin\nMohandiseen\nMohandeseen",
    "الدقي": "Dokki", "العجوزة": "Agouza", "إمبابة": "Imbaba", "ميدان الجيزة": "Giza Square", "شارع فيصل": "منطقة فيصل\nFaisal Street",
    "الهرم": "شارع الهرم\nHaram", "حدائق الأهرام": "Hadayek El Ahram", "السادس من أكتوبر": "6 أكتوبر\nمدينة أكتوبر\n6 October\nOctober City",
    "الشيخ زايد": "Sheikh Zayed", "القرية الذكية": "Smart Village", "المعادي": "Maadi", "المقطم": "Mokattam",
    "حلوان": "Helwan", "مصر القديمة": "Old Cairo", "السيدة زينب": "Sayeda Zeinab", "العباسية": "Abbassia",
    "مدينة نصر": "Nasr City", "مصر الجديدة": "Heliopolis", "النزهة": "النزهة الجديدة\nNozha", "شيراتون": "مساكن شيراتون\nSheraton",
    "مطار القاهرة": "قرية البضائع\nCairo Airport", "عين شمس": "Ain Shams", "المطرية": "Matareya", "شبرا": "Shubra",
    "شبرا الخيمة": "Shubra El Kheima", "رمسيس": "Ramses", "العتبة": "Ataba",
    "التجمع الخامس": "القاهرة الجديدة\nالتجمع\nالتجمع الأول\nFifth Settlement\nNew Cairo", "الرحاب": "Rehab", "مدينتي": "Madinaty",
    "الشروق": "مدينة الشروق\nShorouk", "العبور": "مدينة العبور\nObour", "مدينة بدر": "Badr City",
    "العاشر من رمضان": "10 رمضان\n10th of Ramadan", "العاصمة الإدارية": "العاصمة الجديدة\nNew Capital", "مدينة السادات": "Sadat City",
}


def add_starting_areas():
    if frappe.db.count(AREA):
        return
    for name, aliases in STARTING_AREAS.items():
        frappe.get_doc({"doctype": AREA, "area_name": name, "aliases": aliases, "enabled": 1}).insert(ignore_permissions=True)
