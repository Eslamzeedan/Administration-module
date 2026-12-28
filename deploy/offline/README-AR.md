# ترقية EuP Administration إلى 4.2.1 بدون إنترنت

الحزمة مخصصة لموقع `erp.eup-cairo.local` الموجود بالفعل في Bench مستقل على Frappe/ERPNext v16. حزمة `from-4.1.0` تبدأ من الإصدار 4.1.0 المنشور، كوميت `0dd9a6867cdddff39e3267d42416d3f3e15e0acb` المكتوب في `base-commit.txt`، وبترفض أي إصدار تاني. من غير الملف ده السكربت بيبدأ من 4.0.2 (`488ad01bf8e2b701e4dcd743e1e81ce3fc7d9035`)، ولازم `update.bundle` يتبني من نفس الكوميت قبل حساب `SHA256SUMS.txt`. ما فيهاش خطوات إلغاء تثبيت أو حذف موقع أو قاعدة بيانات. لا تطبقها على Bench بيخدم مواقع تانية.

## قبل البدء

- انقل `EuP-Administration-4.2.1-Offline-from-4.1.0.tar.gz` للسيرفر ثم طابق SHA-256 مع ملف `SHA256SUMS.txt` الخارجي في الإصدار على GitHub. استخدم نسخة من الـBench عليها الأدوات والاعتمادات الحالية جاهزة. التطبيق كان مثبتًا بالفعل، والحزمة ما بتحتاجش تنزيل مكتبات Python للتحديث العادي.
- اشتغل بحساب مالك Bench زي `eup`. حدد وقت توقف الخدمة، وتأكد إن مفيش عمليات كتابة خارج Frappe أو شغل خلفية بيتعامل مع السجلات أثناء النسخ والترحيل. خلّي نسخة احتياطية منفصلة وتأكد إن عندك مفتاح فك تشفير النسخ لو النسخ المشفّرة مفعّلة.
- راجع إعدادات توجيه الأقسام في بيئة الاختبار قبل نقلها. السكربت لا يضيف إعدادات وحسابات Stage، وما بيفعّلش Firebase على الإنتاج.

## الأوامر على السيرفر

```bash
cd ~
tar -xzf EuP-Administration-4.2.1-Offline-from-4.1.0.tar.gz
bash ~/eup-421-offline/update.sh check
bash ~/eup-421-offline/update.sh apply
```

اكتب اسم الموقع لما يطلبه السكربت. `check` للقراءة فقط. `apply` يحفظ كود الموقع وإعداده، ويدخل وضع الصيانة، وينسخ قاعدة البيانات والملفات، ويتحقق من ملفات النسخة الاحتياطية. بعد كده يعمل ترقية Git آمنة للأمام، ثم يضبط `adm_single_navigation` على 1 لو مالوش قيمة في إعدادات الموقع، وبعدها `migrate` و`build` ويفحص معرّفات سجلات الإدارة القديمة. لو Bench عندك في مسار غير الافتراضي، صدّر `EUP_BENCH_DIR` قبل الأوامر.

بعد ما ترى `Upgrade passed`، نفّذ من Bench:

```bash
cd ~/frappe-bench
bench restart
bash ~/eup-421-offline/update.sh finish /home/eup/eup-upgrade-backups/PASTE-THE-PRINTED-DIRECTORY
bench --site erp.eup-cairo.local list-apps
(cd sites && ../env/bin/python ~/eup-421-offline/check-desk.py erp.eup-cairo.local)
```

الفحص الأخير للقراءة فقط. السليم إنه يطبع `EuP Administration | SHOWN | main screen` وفي الآخر `DESK READY`. لو طبع `STOP` هيكتب السبب بعدها. حدّث المتصفح بـ`Ctrl+Shift+R` عشان الأيقونة تظهر.

استخدم مسار النسخة الاحتياطية اللي طبعه `apply` حرفيًا. بعد إغلاق الصيانة افتح Desk واختبر حساب موظف موجود وطلبات قائمة، ثم جرب Pilot على جهاز تجربة.

`finish` يرفض فتح الموقع لو لقى عملية ويب أو عامل خلفية بدأت قبل الترقية. نفّذ `bench restart` وأعد الأمر. لو الخدمة شغالة في مكان حسابك ما يقدرش يشوفه، تأكد بنفسك من إعادة تشغيلها ثم شغّل `finish` مع `EUP_RESTART_CONFIRMED=1` قبل الأمر.

## لو توقف `apply`

- **قبل اكتمال النسخة الاحتياطية:** الكود وقاعدة البيانات لم يتغيروا. السكربت يرجّع حالة الصيانة الأصلية. صلّح السبب وشغّل `apply` من جديد.
- **بعد اكتمالها، مثلًا فشل `migrate` أو `build`:** الموقع يفضل في الصيانة. اقرأ الخطأ وصلّح سببه، ثم كمّل من نفس النقطة ونفس النسخة الاحتياطية بالأمر اللي طبعه السكربت:

```bash
bash ~/eup-421-offline/update.sh resume /home/eup/eup-upgrade-backups/PASTE-THE-PRINTED-DIRECTORY
```

`resume` يرفض العمل لو الموقع اتفتح بعد النسخة الاحتياطية أو لو السجلات اتغيرت عنها. لو قررت الرجوع للإصدار السابق بدل الاستكمال، اتبع خطة التراجع.

## خطة التراجع

1. خلي الموقع في وضع الصيانة، وأوقف الكتابات واحفظ أي بيانات اتسجلت بعد وقت النسخة. مؤشر `previous-commit.txt` والفرع `eup-before-4.2.1-...` بيحددوا الكود السابق. اختبر النسخة الاحتياطية باستعادتها أولًا على Bench معزول.
2. الاستعادة الكاملة تحتاج **كود الإصدار السابق وقاعدة البيانات والملفات وإعدادات الموقع من نفس نقطة النسخ**. ملف `site_config.before.json` يحتوي إعدادات خاصة. احفظه في مكان محمي. استعادة قاعدة البيانات قد تحتاج حساب MariaDB إداري. أدخل بيانات الاعتماد محليًا عند الطلب.
3. بعد تحديد ملفات النسخ الفعلية في مجلد `site`، تُستخدم الأوامر التالية تحت إشراف مسؤول الموقع. استبدل الأسهم بالمسارات الدقيقة. لو ظهرت مطالبة فك تشفير، استخدم مفتاح هذه النسخة وفق دليل Frappe وتهيئة الموقع. استعادة قاعدة البيانات تستبدل البيانات الأحدث، فراجعها قبل التنفيذ.

```bash
cd ~/frappe-bench
bench --site erp.eup-cairo.local set-maintenance-mode on
git -C apps/eup_administration switch --detach "$(cat /path/to/backup/previous-commit.txt)"
bench --site erp.eup-cairo.local restore /path/to/database-backup.sql.gz \
  --with-public-files /path/to/public-files-backup.tar \
  --with-private-files /path/to/private-files-backup.tar
bench --site erp.eup-cairo.local migrate
bench build --app eup_administration
bench --site erp.eup-cairo.local clear-cache
bench restart
```

بعد تأكيد سلامة الاستعادة، أعد حالة الصيانة الأصلية. لو كانت الخدمة مفتوحة قبل الترقية، استخدم `bench --site erp.eup-cairo.local set-maintenance-mode off`. استرجع أي تغييرات لازمة في إعدادات الموقع من النسخة الخاصة قبل الإقلاع.

`restore` ما بيرجّعش إعدادات الموقع. لو `adm_single_navigation` مش موجود في `site_config.before.json`، يبقى الترقية هي اللي أضافته. احذفه قبل `migrate` بالأمر `bench --site erp.eup-cairo.local set-config adm_single_navigation None`.

## التطبيق

- **Pilot 1.15.0** موقّع بمفتاح إصدار مستقل. لو الجهاز عليه Pilot قديم موقّع بمفتاح الاختبار، Android هيرفض التحديث فوقه. جرّب على جهاز جديد أو أزل APK القديم على الجهاز المعني ثم ثبّت الجديد وسجل دخولك. الإزالة تمسح جلسة وإعدادات التطبيق المحلية. الطلبات محفوظة على السيرفر.
- نسخة Pilot المنشورة تدعم صندوق الإشعارات والتحديث السريع والتطبيق مفتوح. إعداد FCM الفوري في الخلفية متاح بالبناء الاختياري من `android/Pilot/push`. سجّل الحزمة `com.eupegypt.administration.pilot` في مشروع Firebase خاص بالإنتاج، وحط إعداد التطبيق في `android/Pilot/push/google-services.json`، وابنِ نسخة الموظفين بالأمر `gradle assembleRelease`. نسخة `debug` للتجربة فقط لأنها تسمح بقراءة بيانات التطبيق عبر USB. على السيرفر ثبّت المكتبة من مجلد الـBench بالأمر `./env/bin/pip install 'firebase-admin>=7,<8'`، واضبط اعتماد عامل Frappe ومشروعه خارج الكود، ثم راجع الإعداد بالأمر `bench --site erp.eup-cairo.local execute eup_administration.mobile_push.check_setup`. أبقِ اعتماد Firebase وملفات التوقيع خارج Git.
- APK اختبار Stage الذي يستخدم مشروع الاختبار يتم تسليمه منفصلًا عن أصول GitHub العامة.
