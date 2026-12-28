# Basket Ekranı

Uygulamalarını basket atarak açtığın bir ana ekran. Listeden bir uygulama seç, topu geri çekip bırak; top potaya girerse uygulama açılır.

| Klasör | Ne |
| --- | --- |
| `masaustu/` | Linux için oyun (Python, GTK 3, Cairo) |
| `eklenti/` | Oyunu duvar kağıdının yerine, pencerelerin arkasında çalıştıran GNOME 50 eklentisi |
| `telefon/` | Android ana ekranı (Android 8 ve üstü) |

## Kurulum

Bilgisayar için Python 3, PyGObject, pycairo ve GTK 3 gerekir:

```
./install.sh
```

Telefon için JDK 21 ve Android SDK 35 ile `telefon` klasöründe:

```
gradle assembleDebug
```

## Tuşlar

- Fare ya da parmak: topu çek ve bırak
- `Space`: topu geri al
- `Tab`: uygulama listesi
- `F11`: tam ekran, `Esc`: çıkış

## Forma

Bilgisayarda formadaki isim ve numara `~/.config/basket-ekrani/forma` dosyasından okunur: ilk satır isim, ikinci satır numara. Telefonda `GameView.java` içindeki `PLAYER_NAME` ve `PLAYER_NUM` değiştirilir.
