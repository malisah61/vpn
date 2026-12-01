# Kalkan VPN

Mehmet Ali'nin kişisel kullanımı için WireGuard tabanlı Android VPN uygulaması.

## İndir
En son APK: **Releases → en üstteki sürüm → `KalkanVPN.apk`**

## Kullanım
1. Bir WireGuard ayar dosyası (`.conf`) edin. Ücretsiz yol: Proton VPN'de ücretsiz hesap aç →
   account.protonvpn.com → **Downloads → WireGuard configuration** → platform Android,
   ücretsiz bir sunucu seç → dosyayı indir.
2. Uygulamada **Dosyadan ekle** ile dosyayı seç (ya da metnini **Yapıştır**).
3. **BAĞLAN**'a bas, Android'in VPN iznine Tamam de.

İleride kendi sunucun olursa (ör. bir bulut sunucusuna WireGuard kurup), onun `.conf`
dosyasını da aynı şekilde ekleyebilirsin. Birden fazla profil tutulabilir.

## Teknik
- Kotlin, `com.wireguard.android:tunnel` (resmi WireGuard kütüphanesi)
- GitHub Actions her `main` push'unda imzalı APK derler ve Release'e koyar.
- Uygulama sabit `keystore/vpn.jks` ile imzalanır, böylece güncellemeler üstüne kurulur.
