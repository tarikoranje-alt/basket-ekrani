#!/bin/bash
# Basket Ekranı'nı uygulama menüsüne, masaüstü eklentisini GNOME'a kurar.
set -e
D=$(cd "$(dirname "$0")" && pwd); S=~/.local/share; U=basket-masaustu@tarik
mkdir -p $S/basket-ekrani $S/applications $S/icons/hicolor/scalable/apps $S/gnome-shell/extensions/$U
install -m755 "$D/masaustu/basket_ekrani.py" $S/basket-ekrani/
cp "$D/icon.svg" $S/icons/hicolor/scalable/apps/basket-ekrani.svg
cp "$D/eklenti/$U"/* $S/gnome-shell/extensions/$U/
cat > $S/applications/basket-ekrani.desktop <<X
[Desktop Entry]
Type=Application
Name=Basket Ekranı
Comment=Uygulamaları basket atarak aç
Exec=python3 $HOME/.local/share/basket-ekrani/basket_ekrani.py
Icon=basket-ekrani
Terminal=false
Categories=Game;
StartupNotify=true
X
update-desktop-database $S/applications 2>/dev/null || true
# simge önbelleği tutma: eskiyince yeni simgeleri gizliyor
rm -f $S/icons/hicolor/icon-theme.cache; touch $S/icons/hicolor
echo "Kuruldu: uygulama menüsünde 'Basket Ekranı'."
echo "Masaüstü olarak kullanmak için oturumu bir kez kapatıp aç, sonra: gnome-extensions enable $U"
