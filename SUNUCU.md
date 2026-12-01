# Kendi Kalkan VPN sunucunu kur (Oracle Cloud — ücretsiz)

Toplam süre: ~20 dakika. Hepsi telefondan, tarayıcıyla yapılabilir.
Sonunda elinde **sadece sana ait**, engel listelerinde olmayan, iki modlu bir sunucu olur:

| Mod | Yöntem | Ne zaman |
|---|---|---|
| 🚀 Hızlı | WireGuard (UDP 51820) | Hat engellemiyorsa en hızlısı |
| 🥷 Gizli | Xray VLESS + REALITY (TCP 443) | Engel varsa. Trafik sıradan bir web sitesine (microsoft.com) giriş gibi görünür |
| ⚡ Otomatik | İkisi | Önce Hızlı'yı dener, olmazsa kendiliğinden Gizli'ye geçer |

---

## 1. Oracle Cloud hesabı aç

1. **signup.oraclecloud.com** adresine git (telefonda tarayıcıyı *masaüstü sitesi* moduna almak işini kolaylaştırır).
2. Bilgilerini gir. **Home Region (ana bölge)** sorulduğunda **Germany Central (Frankfurt)** seç.
   Türkiye'ye en yakın ve hızlı olanlardan biri. ⚠️ Bu seçim sonradan değiştirilemez, ücretsiz sunucular sadece ana bölgede açılır.
3. Kart doğrulaması istenir: **para çekilmez**, sadece gerçek kişi olduğunu doğrular.
   Bazı banka kartlarını kabul etmeyebilir; olmazsa farklı bir kartla dene (sanal kart da olur).
4. Hesap "Always Free" olarak açılır. Ücretli plana geçmedikçe asla ücret alınmaz.

## 2. Cloud Shell'de SSH anahtarı üret

Oracle paneline girince sağ üstteki **`>_`** simgesine (**Cloud Shell**) bas. Tarayıcıda bir terminal açılır.
Şunu yapıştır ve Enter'a bas:

```bash
ssh-keygen -t ed25519 -N "" -f ~/.ssh/id_ed25519 -q; cat ~/.ssh/id_ed25519.pub
```

Çıkan `ssh-ed25519 AAAA...` ile başlayan **tek satırı** kopyala. Bir sonraki adımda lazım.

## 3. Sunucuyu oluştur

1. Menü (☰) → **Compute** → **Instances** → **Create instance**.
2. **Name:** `kalkan`
3. **Image and shape** → **Edit**:
   - Image: **Canonical Ubuntu 24.04** (ya da 22.04)
   - Shape: **VM.Standard.E2.1.Micro** (*Always Free-eligible* yazar). Bu yeterli.
     (Alternatif: Ampere **VM.Standard.A1.Flex** 1 OCPU / 6 GB, daha güçlü ama bazen "Out of capacity" der.)
4. **Networking:** varsayılan kalsın, **Assign a public IPv4 address** seçili olsun.
5. **Add SSH keys** → **Paste public keys** → 2. adımda kopyaladığın satırı yapıştır.
6. **Create**. 1–2 dakikada durum **RUNNING** olur. Sayfadaki **Public IP address**'i not et.

## 4. Portları aç (çok önemli)

Oracle varsayılan olarak her şeyi kapatır.

1. Sunucu sayfasında **Primary VNIC** altındaki **Subnet** linkine bas.
2. **Security Lists** → **Default Security List for …** → **Add Ingress Rules**.
3. İlk kural: Source CIDR `0.0.0.0/0`, IP Protocol **TCP**, Destination Port Range **443** → **Add Ingress Rules**.
4. Tekrar **Add Ingress Rules**: Source CIDR `0.0.0.0/0`, IP Protocol **UDP**, Destination Port Range **51820**.

(Sunucunun kendi güvenlik duvarını kurulum betiği açıyor, sen sadece bu paneli yap.)

## 5. Kurulum betiğini çalıştır

Cloud Shell'e dön ve şunu yaz (`IP` yerine kendi sunucunun IP'sini koy):

```bash
ssh -o StrictHostKeyChecking=accept-new ubuntu@IP
```

Bağlanınca tek komut:

```bash
curl -fsSL https://raw.githubusercontent.com/malisah61/vpn/main/sunucu/kur.sh | sudo bash
```

2–3 dakika sürer. Sonunda yeşil **KURULUM TAMAM** yazısı ve uzun bir **`kalkan://...`** linki çıkar.

## 6. Telefona ekle

1. `kalkan://` ile başlayan linkin **tamamını** seç ve kopyala.
   (Uzun bas → tüm satırı seç. Kaçırırsan tekrar görmek için: `sudo cat /root/kalkan-baglanti.txt`)
2. Kalkan VPN'i aç → **📋 Yapıştır**. Uygulama panodaki linki kendisi bulur → **Ekle**.
3. Mod: **⚡ Otomatik** → **BAĞLAN**.
4. **🌍 Bağlantıyı test et** → Almanya görünmeli. ✅

---

## Sorun giderme

| Belirti | Çözüm |
|---|---|
| Gizli mod: "sunucuya ulaşılamadı" | 4. adımdaki **TCP 443** kuralını kontrol et |
| Hızlı mod hep düşüyor, Otomatik Gizli'ye geçiyor | Normal: hattın WireGuard'ı engelliyor. Gizli mod zaten bunun için var |
| Cloud Shell'de `ssh` bağlanmıyor | Sunucu RUNNING mi? IP doğru mu? 1–2 dk bekleyip tekrar dene |
| Betik "Xray kurulamadı" dedi | `curl -fsSL ... \| sudo bash` komutunu tekrar çalıştır (güvenli, anahtarlar korunur) |
| Linki kaybettim | Sunucuya bağlan → `sudo cat /root/kalkan-baglanti.txt` |
| Banka/e-Devlet açılmıyor | Uygulamada **"Türk siteleri VPN dışında"** açık olsun (Gizli modda geçerli) |

## Güvenlik notları

- Bağlantı linki sunucunun **anahtarıdır**. Kimseyle paylaşma; paylaşırsan o kişi de senin sunucunu kullanır.
- Sızdığını düşünürsen sunucuda `sudo rm /etc/kalkan/ayarlar.env` deyip betiği tekrar çalıştır: yeni anahtarlar ve yeni link üretilir, eskisi geçersiz olur.
