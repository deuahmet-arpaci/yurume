# Yürüyüş Rotam (TÜBİTAK 2204-A prototipi)

Kotlin + Jetpack Compose Android uygulaması. OpenStreetMap yaya ağı + rakım (Open-Meteo) + topluluk puanları (Firebase Realtime Database)
ile çok kriterli A* ve kalori hedefli döngü rota üretir. Google hesabıyla giriş yapılır, yürüyüş geçmişi ve yorumlar Firebase'e kaydedilir.

## Kurulum (bir kez)
1. Firebase Console → proje `walk-55446` → **Proje ayarları → Uygulamalarınız → Android ekle**
   - Paket adı: `com.yuruyus.rota`
   - SHA-1: Android Studio → Gradle → `app > Tasks > android > signingReport` (debug SHA-1)
2. **Authentication → Sign-in method → Google**'ı etkinleştirin.
3. SHA-1'i ekledikten ve Google'ı açtıktan SONRA `google-services.json` dosyasını indirip `app/` klasörüne koyun.
   (İçinde `client_type: 3` kaydı olmalı; yoksa `default_web_client_id` üretilmez ve derleme hata verir.)
4. **Realtime Database → Kurallar**: `database.rules.json` içeriğini yapıştırın (test modu 30 günde sona erer).
5. Android Studio'da klasörü açın → Sync → telefonda çalıştırın (Google Play hizmetli cihaz/emülatör).

## Firebase veri şeması
```
users/{uid}/profile/weightKg
users/{uid}/walks/{id}: startedAt, durationS, distanceM, kcal, mode, track("lat,lon;..."), comment, ratings{kriter:1-5}
segments/{osmWayId}/votes/{uid}: {safety, quiet, ..., ts}      <- yol başına kullanıcı başına tek oy
spots/{uid_latCell_lonCell}: lat, lon, wayId, wayName, uid, ratings{kriter:1-5}, comment, ts   <- nokta bazlı geri bildirim (~75 m etki)
users/{uid}/feedback/{aynı id}: kullanıcının kendi nokta geri bildirimleri
pois/{id}: lat, lon, category, note, createdBy, createdAt, votes/{uid}=true
```
Bayesyen ortalama: Y = (C·m + Σpuan)/(C + n); m = OSM etiketlerinden önsel puan, C = 3 (Router.kt).

## APK üretme
Android Studio → **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
Dosya: `app/build/outputs/apk/debug/app-debug.apk` (telefona kopyalayıp kurabilirsiniz).
Giriş "no credentials available" hatası verirse: cihazda Google hesabı ekli olmalı, SHA-1 Firebase'e eklenmiş olmalı ve
SHA-1 eklendikten sonra indirilen güncel `google-services.json` `app/` klasöründe olmalı.

## Misafir girişi
Firebase Console → Authentication → Sign-in method → **Anonymous** (Anonim) sağlayıcısını etkinleştirin.
Giriş ekranındaki "Hesapsız devam et" düğmesi bu yöntemi kullanır; Google hesabı / SHA-1 gerekmez.
