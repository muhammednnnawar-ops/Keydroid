# دليل نشر Keydroid على Google Play Store

تم تصميم وبناء **Keydroid** (`com.muhammednawar.keydroid`) ليكون متوافقاً بالكامل مع سياسات **Google Play** لعام 2025/2026:
- **targetSdk = 35** (Android 15).
- **بدون صلاحية الإنترنت (`INTERNET`)** — خصوصية 100% محلية.
- **بدون Shizuku / بدون HiddenApiBypass / بدون AccessibilityService** — قراءة الحافظة تتم عبر API أندرويد الرسمي للكيبورد (`InputMethodService`).
- **بدون خطوط أو ملفات محمية بحقوق ملكية** (يستخدم إيموجي النظام وتصميم نظيف مرسوم بالكود).

---

## 1. إنشاء مفتاح التوقيع الرسمي للـ Play Store (مرة واحدة فقط)
لرفع ملف `.aab` على Google Play تحتاج مفتاح توقيع (Upload Keystore) احتفظ به في مكان آمن ولا تضعه داخل الكود:

```bash
keytool -genkey -v -keystore keydroid-upload.jks \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -alias keydroid
```

ثم حوّله إلى Base64 لوضعه في **GitHub Repository Secrets**:
```bash
base64 -i keydroid-upload.jks | pbcopy
```

وفي GitHub → **Settings → Secrets and variables → Actions** أضف 4 أسرار (Secrets):
1. `KEYSTORE_BASE64`: النص المنسوخ من الأمر أعلاه.
2. `KEYSTORE_PASSWORD`: كلمة سر الـ Keystore.
3. `KEY_ALIAS`: `keydroid`
4. `KEY_PASSWORD`: كلمة سر المفتاح.

بعد إضافتها، أي تشغيل لـ GitHub Actions سيوقّع `Keydroid.aab` و `Keydroid.apk` بمفتاحك الرسمي تلقائياً!

---

## 2. نصائح مهمة لقبول التطبيق في Google Play من أول مرة
1. **اسم التطبيق ووصف المتجر (Trademark Safety):**
   - تجنّب كتابة كلمة `"iOS Keyboard"` أو `"iPhone Keyboard"` كعنوان رئيسي أو ادّعاء الانتساب لشركة Apple.
   - استخدم اسماً نظيفاً مثل: **`Keydroid — Clean Keyboard & Clipboard Manager`** ووصفاً يركز على التصميم الأنيق والكتابة السريعة وإدارة الحافظة الأوفلاين.
2. **نموذج أمان البيانات (Data Safety Form):**
   - اختر **"No — Does your app collect or share any of the required user data types?"** (التطبيق لا يمتلك صلاحية `INTERNET` أصلاً).
3. **سياسة الخصوصية (Privacy Policy URL):**
   - يمكنك استضافة صفحة HTML بسيطة على GitHub Pages تذكر بوضوح:
     > "Keydroid operates 100% offline. It does not request internet permission, does not collect, transmit, or share any typed text, clipboard history, or personal data. All clipboard entries, text replacements, and learned words stay strictly on your device in local storage and can be cleared anytime."
4. **رفع الـ AAB:**
   - حمّل ملف `Keydroid.aab` من GitHub Releases أو Artifacts وارفعه مباشرة في **Google Play Console → Production / Internal Testing**.
