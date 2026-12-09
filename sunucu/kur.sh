#!/usr/bin/env bash
# ============================================================
#  Kalkan VPN — sunucu kurulumu (tek komut)
#  Ubuntu 22.04 / 24.04 ve Debian 12 üzerinde test edilmek üzere yazıldı.
#
#  Kurar:
#   • Xray VLESS + REALITY (TCP 443)  → "Gizli mod": trafik sıradan HTTPS gibi görünür
#   • WireGuard (UDP 51820)           → "Hızlı mod": engel yoksa en hızlısı
#   • BBR + ağ ayarları               → zayıf/dalgalı hatlarda daha yüksek hız
#
#  Kullanım:
#   curl -fsSL https://raw.githubusercontent.com/malisah61/vpn/main/sunucu/kur.sh | sudo bash
#
#  Tekrar çalıştırmak güvenlidir: anahtarlar korunur, aynı bağlantı linki tekrar yazdırılır.
#  Ayarlar (isteğe bağlı, ortam değişkeni olarak):
#   SNI=www.microsoft.com   Reality'nin taklit edeceği site
#   WG_PORT=51820           WireGuard portu
#   KAYNAK_SINIRI=1         Başka işler de çalışan bir sunucuda Xray'i 1 çekirdek / 512 MB ile sınırla
#
#  Başka servislerin çalıştığı bir sunucuda (ör. ufw açık bir bot sunucusu) da güvenle çalışır:
#  ufw varsa kurallar ufw ile eklenir, mevcut servislere ve güvenlik duvarına dokunulmaz.
# ============================================================
set -euo pipefail

SNI="${SNI:-www.microsoft.com}"
WG_PORT="${WG_PORT:-51820}"
XRAY_PORT=443
STATE_DIR=/etc/kalkan
STATE="$STATE_DIR/ayarlar.env"

yesil() { printf '\033[1;32m%s\033[0m\n' "$*"; }
sari()  { printf '\033[1;33m%s\033[0m\n' "$*"; }
kirmizi() { printf '\033[1;31m%s\033[0m\n' "$*"; }
adim()  { printf '\n\033[1;36m▶ %s\033[0m\n' "$*"; }

[ "$(id -u)" -eq 0 ] || { kirmizi "Bu betik root yetkisiyle çalışmalı: başına 'sudo' ekle."; exit 1; }
command -v apt-get >/dev/null || { kirmizi "Sadece Ubuntu/Debian destekleniyor."; exit 1; }

adim "Paketler kuruluyor"
export DEBIAN_FRONTEND=noninteractive
# Kurulum sırasında başka servisler kendiliğinden yeniden başlatılmasın
export NEEDRESTART_SUSPEND=1 NEEDRESTART_MODE=l
# Otomatik güncellemeler apt'yi kilitlemişse en fazla 10 dk bekle
APT=(apt-get -o DPkg::Lock::Timeout=600 -y -qq)
"${APT[@]}" update
"${APT[@]}" install curl ca-certificates openssl wireguard wireguard-tools qrencode iptables iproute2 python3 >/dev/null
UFW_AKTIF=0
if command -v ufw >/dev/null && ufw status 2>/dev/null | grep -q "Status: active"; then
  UFW_AKTIF=1
elif ! command -v ufw >/dev/null; then
  # Kalıcı güvenlik duvarı kuralları için (Oracle imajlarında zaten var).
  # ufw yüklü sistemlerde KURULMAZ: iptables-persistent ufw'yi kaldırır.
  "${APT[@]}" install iptables-persistent >/dev/null 2>&1 || true
fi

adim "Sunucunun dış IP adresi bulunuyor"
IP="$(curl -4 -fsS --max-time 10 https://api.ipify.org || curl -4 -fsS --max-time 10 https://ifconfig.me || true)"
[ -n "$IP" ] || { kirmizi "Dış IP bulunamadı. İnternet bağlantısını kontrol et."; exit 1; }
NIC="$(ip -4 route show default | awk '{print $5; exit}')"
yesil "IP: $IP   Ağ kartı: $NIC"

adim "Hız ayarları (BBR, büyük tamponlar, yönlendirme)"
cat > /etc/sysctl.d/99-kalkan.conf <<EOF
net.core.default_qdisc = fq
net.ipv4.tcp_congestion_control = bbr
net.ipv4.ip_forward = 1
net.ipv4.tcp_fastopen = 3
net.ipv4.tcp_mtu_probing = 1
net.ipv4.tcp_slow_start_after_idle = 0
net.core.rmem_max = 67108864
net.core.wmem_max = 67108864
net.ipv4.tcp_rmem = 4096 87380 67108864
net.ipv4.tcp_wmem = 4096 65536 67108864
net.core.netdev_max_backlog = 16384
EOF
modprobe tcp_bbr 2>/dev/null || true
sysctl --system >/dev/null
yesil "Tıkanıklık denetimi: $(sysctl -n net.ipv4.tcp_congestion_control)"

adim "Xray kuruluyor"
# Resmî kurulum betiği, belirli bir sürüme sabitlenmiş (sonradan değişirse habersiz farklı kod çalışmasın)
XRAY_INSTALL_REF=9d3ad49a3294d4c1d042f1fb6a16360b4d1befd1
bash -c "$(curl -fsSL "https://raw.githubusercontent.com/XTLS/Xray-install/$XRAY_INSTALL_REF/install-release.sh")" @ install >/dev/null
XRAY=/usr/local/bin/xray
[ -x "$XRAY" ] || { kirmizi "Xray kurulamadı."; exit 1; }
yesil "$($XRAY version | head -1)"

mkdir -p "$STATE_DIR"; chmod 700 "$STATE_DIR"
if [ -f "$STATE" ]; then
  # shellcheck disable=SC1090
  . "$STATE"
  yesil "Önceki anahtarlar bulundu, korunuyor."
else
  adim "Anahtarlar üretiliyor"
  UUID="$($XRAY uuid)"
  KEYS="$($XRAY x25519)"
  # Eski sürüm: "Private key: ..  Public key: .."   Yeni sürüm: "PrivateKey: ..  Password: .."
  XPRIV="$(echo "$KEYS" | awk -F': *' '/^Private/{print $2; exit}')"
  XPUB="$(echo "$KEYS"  | awk -F': *' '/^(Public|Password)/{print $2; exit}')"
  SID="$(openssl rand -hex 8)"
  WG_SPRIV="$(wg genkey)"; WG_CPRIV="$(wg genkey)"; WG_PSK="$(wg genpsk)"
  [ -n "$XPRIV" ] && [ -n "$XPUB" ] || { kirmizi "Reality anahtarı üretilemedi:"; echo "$KEYS"; exit 1; }
  cat > "$STATE" <<EOF
UUID='$UUID'
XPRIV='$XPRIV'
XPUB='$XPUB'
SID='$SID'
WG_SPRIV='$WG_SPRIV'
WG_CPRIV='$WG_CPRIV'
WG_PSK='$WG_PSK'
EOF
  chmod 600 "$STATE"
fi
WG_SPUB="$(echo "$WG_SPRIV" | wg pubkey)"
WG_CPUB="$(echo "$WG_CPRIV" | wg pubkey)"

adim "Xray REALITY ayarlanıyor (TCP $XRAY_PORT, $SNI kılığında)"
DOLU="$(ss -ltnpH "sport = :$XRAY_PORT" 2>/dev/null | grep -v '"xray"' || true)"
if [ -n "$DOLU" ]; then
  kirmizi "TCP $XRAY_PORT başka bir program tarafından kullanılıyor, ona dokunmuyorum:"
  echo "$DOLU"
  exit 1
fi
cat > /usr/local/etc/xray/config.json <<EOF
{
  "log": { "loglevel": "warning" },
  "inbounds": [{
    "listen": "0.0.0.0",
    "port": $XRAY_PORT,
    "protocol": "vless",
    "settings": {
      "clients": [{ "id": "$UUID", "flow": "xtls-rprx-vision" }],
      "decryption": "none"
    },
    "streamSettings": {
      "network": "tcp",
      "security": "reality",
      "realitySettings": {
        "show": false,
        "dest": "$SNI:443",
        "xver": 0,
        "serverNames": ["$SNI"],
        "privateKey": "$XPRIV",
        "shortIds": ["$SID"]
      },
      "sockopt": { "tcpFastOpen": true }
    },
    "sniffing": { "enabled": true, "destOverride": ["http", "tls", "quic"], "routeOnly": true }
  }],
  "outbounds": [
    { "protocol": "freedom", "tag": "direct" },
    { "protocol": "blackhole", "tag": "block" }
  ],
  "routing": {
    "rules": [
      { "type": "field", "ip": ["geoip:private"], "outboundTag": "block" },
      { "type": "field", "protocol": ["bittorrent"], "outboundTag": "block" }
    ]
  }
}
EOF
$XRAY run -test -config /usr/local/etc/xray/config.json >/dev/null
if [ "${KAYNAK_SINIRI:-0}" = "1" ]; then
  # Aynı sunucudaki diğer işleri asla yavaşlatmasın
  mkdir -p /etc/systemd/system/xray.service.d
  cat > /etc/systemd/system/xray.service.d/20-kalkan-sinir.conf <<EOF
[Service]
CPUQuota=100%
MemoryMax=512M
Nice=5
EOF
  systemctl daemon-reload
  yesil "Kaynak sınırı: en fazla 1 çekirdek, 512 MB bellek"
fi
systemctl enable xray >/dev/null 2>&1
systemctl restart xray

adim "WireGuard ayarlanıyor (UDP $WG_PORT)"
cat > /etc/wireguard/wg0.conf <<EOF
[Interface]
Address = 10.66.66.1/24
ListenPort = $WG_PORT
PrivateKey = $WG_SPRIV
MTU = 1420
PostUp = iptables -I FORWARD -i %i -j ACCEPT; iptables -I FORWARD -o %i -j ACCEPT; iptables -t nat -A POSTROUTING -s 10.66.66.0/24 -o $NIC -j MASQUERADE; iptables -t mangle -A FORWARD -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu
PostDown = iptables -D FORWARD -i %i -j ACCEPT; iptables -D FORWARD -o %i -j ACCEPT; iptables -t nat -D POSTROUTING -s 10.66.66.0/24 -o $NIC -j MASQUERADE; iptables -t mangle -D FORWARD -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu

[Peer]
PublicKey = $WG_CPUB
PresharedKey = $WG_PSK
AllowedIPs = 10.66.66.2/32
EOF
chmod 600 /etc/wireguard/wg0.conf
systemctl enable wg-quick@wg0 >/dev/null 2>&1
systemctl restart wg-quick@wg0

adim "Güvenlik duvarı portları açılıyor"
ac_port() { # $1=proto $2=port
  iptables -C INPUT -p "$1" --dport "$2" -j ACCEPT 2>/dev/null || iptables -I INPUT -p "$1" --dport "$2" -j ACCEPT
}
if [ "$UFW_AKTIF" = "1" ]; then
  # Mevcut ufw kurallarına sadece ekleme yapılır
  ufw allow "$XRAY_PORT/tcp" comment 'Kalkan VPN Reality' >/dev/null
  ufw allow "$WG_PORT/udp" comment 'Kalkan VPN WireGuard' >/dev/null
  ufw route allow in on wg0 out on "$NIC" comment 'Kalkan VPN WireGuard' >/dev/null
  yesil "ufw: TCP $XRAY_PORT, UDP $WG_PORT ve wg0 yönlendirmesi eklendi"
else
  ac_port tcp "$XRAY_PORT"
  ac_port udp "$WG_PORT"
  if command -v netfilter-persistent >/dev/null; then netfilter-persistent save >/dev/null 2>&1 || true; fi
fi

adim "Bağlantı bilgisi hazırlanıyor"
WG_CLIENT="[Interface]
PrivateKey = $WG_CPRIV
Address = 10.66.66.2/32
DNS = 1.1.1.1, 1.0.0.1
MTU = 1280

[Peer]
PublicKey = $WG_SPUB
PresharedKey = $WG_PSK
Endpoint = $IP:$WG_PORT
AllowedIPs = 0.0.0.0/0, ::/0
PersistentKeepalive = 25"

json_kacis() { python3 -c 'import json,sys; print(json.dumps(sys.stdin.read()))' 2>/dev/null || sed -e 's/\\/\\\\/g' -e 's/"/\\"/g' -e ':a;N;$!ba;s/\n/\\n/g' -e 's/^/"/' -e 's/$/"/'; }
WG_JSON="$(printf '%s' "$WG_CLIENT" | json_kacis)"
JSON="{\"n\":\"Kalkan $IP\",\"s\":\"$IP\",\"v\":{\"p\":$XRAY_PORT,\"u\":\"$UUID\",\"k\":\"$XPUB\",\"i\":\"$SID\",\"sni\":\"$SNI\",\"f\":\"xtls-rprx-vision\"},\"w\":$WG_JSON}"
LINK="kalkan://$(printf '%s' "$JSON" | base64 -w0 | tr '+/' '-_' | tr -d '=')"
VLESS="vless://$UUID@$IP:$XRAY_PORT?encryption=none&flow=xtls-rprx-vision&security=reality&sni=$SNI&fp=chrome&pbk=$XPUB&sid=$SID&type=tcp#Kalkan"

OUT=/root/kalkan-baglanti.txt
( umask 077; printf '%s\n' "$LINK" > "$STATE_DIR/link" )
{
  echo "KALKAN VPN BAĞLANTI LİNKİ (uygulamada 'Yapıştır' ile ekle):"
  echo "$LINK"
  echo
  echo "Sadece Gizli mod (başka Xray uygulamaları için):"
  echo "$VLESS"
  echo
  echo "Sadece WireGuard (.conf):"
  echo "$WG_CLIENT"
} > "$OUT"
chmod 600 "$OUT"

adim "Son kontrol"
sorun=0
systemctl is-active --quiet xray && yesil "✓ Xray çalışıyor" || { kirmizi "✗ Xray çalışmıyor: journalctl -u xray"; sorun=1; }
systemctl is-active --quiet wg-quick@wg0 && yesil "✓ WireGuard çalışıyor" || { kirmizi "✗ WireGuard çalışmıyor: journalctl -u wg-quick@wg0"; sorun=1; }
ss -ltn | grep -q ":$XRAY_PORT " && yesil "✓ TCP $XRAY_PORT dinleniyor" || { kirmizi "✗ TCP $XRAY_PORT dinlenmiyor"; sorun=1; }

echo
echo "════════════════════════════════════════════════════════════"
yesil  " KURULUM TAMAM"
echo "════════════════════════════════════════════════════════════"
echo
sari "1) Aşağıdaki linkin TAMAMINI kopyala, Kalkan VPN'de 'Yapıştır'a bas:"
echo
echo "$LINK"
echo
sari "   (Ya da bilgisayar ekranındaysa bu QR kodu telefonla tara:)"
qrencode -t ansiutf8 -m 1 "$LINK" 2>/dev/null || true
echo
sari "2) Bulut panelinde (Oracle: Security List) şu girişleri AÇMAYI unutma:"
echo "     TCP $XRAY_PORT   ve   UDP $WG_PORT"
echo
echo "Bu bilgiler $OUT dosyasına kaydedildi. Tekrar görmek için:  sudo cat $OUT"
exit $sorun
