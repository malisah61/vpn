# Kalkan VPN

Mehmet Ali'nin kişisel kullanımı için engel aşan, iki modlu Android VPN uygulaması + tek komutluk sunucu kurulumu.

## İndir
En son APK: **Releases → en üstteki sürüm → `KalkanVPN.apk`**

## Modlar
| Mod | Altyapı | Özellik |
|---|---|---|
| 🚀 Hızlı | WireGuard | En yüksek hız, düşük pil tüketimi |
| 🥷 Gizli | Xray VLESS + REALITY + XTLS Vision | Trafik sıradan HTTPS gibi görünür, DPI ile ayırt edilmesi çok zor |
| ⚡ Otomatik | İkisi | Hızlı'yı dener; hat engelliyorsa saniyeler içinde Gizli'ye geçer |

Diğer özellikler: Türk siteleri (banka, e-Devlet) VPN dışında seçeneği, DNS ve IPv6 sızıntı koruması,
bağlantı testi (IP/ülke/gecikme), canlı trafik ve gecikme göstergesi, bildirimden tek dokunuşla kesme,
"Her zaman açık VPN" + kill switch desteği.

## Sunucu
Kendi ücretsiz sunucunu kurmak için: **[SUNUCU.md](SUNUCU.md)**

Kısaca, Ubuntu sunucuda:
```bash
curl -fsSL https://raw.githubusercontent.com/malisah61/vpn/main/sunucu/kur.sh | sudo bash
```
Betik Xray Reality (TCP 443) + WireGuard (UDP 51820) + BBR kurar ve uygulamaya yapıştırılacak `kalkan://` linkini verir.

## Desteklenen profil biçimleri
- `kalkan://…` — kendi sunucunun linki (iki mod birden)
- `vless://…?security=reality…` — herhangi bir Reality sunucusu (Gizli mod)
- WireGuard `.conf` dosyası/metni (Hızlı mod)

## Teknik
- Kotlin; `com.wireguard.android:tunnel` (resmi WireGuard) ve `libv2ray.aar` ([AndroidLibXrayLite](https://github.com/2dust/AndroidLibXrayLite), Xray-core; yerleşik TUN)
- GitHub Actions her `main` push'unda Xray kütüphanesini indirir, imzalı APK derler ve Release'e koyar.
- Uygulama sabit `keystore/vpn.jks` ile imzalanır, böylece güncellemeler üstüne kurulur ve profiller korunur.
