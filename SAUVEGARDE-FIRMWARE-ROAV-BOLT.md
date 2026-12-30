# Sauvegarde du firmware du Roav Bolt

[English](ROAV-BOLT-FIRMWARE-BACKUP.md)

Procédure suivie le 23 décembre 2026. Lecture seule : rien n'est écrit dans le Bolt. [Schéma de câblage](Cablage-Roav-Bolt-SeenGreat.png).

## Le point clé : `FTDI_PINOUT=hwspi`

Nos fils ne sont pas soudés sur les broches que le pilote utilise par défaut. **On n'a pas refait les soudures : on a changé le réglage du pilote dans PowerShell.**

| Pastille du Bolt | Brochage par défaut du pilote | **Nos soudures (`hwspi`)** |
|---|---|---|
| CSN | DTR | **CTS** |
| CLK | RTS | **TXD** |
| MOSI | RI | **RXD** |
| MISO | DSR | **RTS** |

GND va sur GND et TEST sur VCCIO, à travers l'interrupteur SW, dans les deux cas.

- Sans ce réglage, l'adaptateur est trouvé mais la puce ne répond pas : `Unable to start read (invalid control data)`.
- D'après sa documentation, le pilote prévoit surtout `hwspi` pour d'autres puces FTDI. Sur ce module FT232RL, il a fonctionné.
- Si un jour les fils sont ressoudés sur DTR, RTS, RI et DSR, il faut au contraire supprimer ce réglage.

## 1. Préparer le PC (une seule fois)

1. Installer BlueSuite 2.6.9.
2. Télécharger csr-spi-ftdi (0.5.3 utilisé) : https://github.com/lorf/csr-spi-ftdi/releases/latest
3. Dans le dossier de BlueSuite, renommer `usbspi.dll` en `usbspi.dll.bak`, puis copier à la place celle de csr-spi-ftdi, en 32 bits.
4. Brancher le SeenGreat et lancer Zadig (https://zadig.akeo.ie) en administrateur : Options → List All Devices → FT232R USB UART → libusbK → Replace Driver. Débrancher puis rebrancher le module.

## 2. Allumer dans le bon ordre

1. Tout éteint, câbler selon le [schéma de câblage](Cablage-Roav-Bolt-SeenGreat.png). Sélecteur du SeenGreat sur **3,3 V**.
2. Masse commune : le GND du MB102 et celui du SeenGreat doivent biper en continuité.
3. Avant de relier le Bolt, vérifier que le MB102 donne 5 V (adaptateur réglé sur 9 V, + au centre).
4. **Fermer SW** (TEST relié à VCCIO).
5. Brancher le SeenGreat au PC, puis allumer le MB102.

## 3. Régler le brochage dans PowerShell, puis sauvegarder la flash

Tout dans **la même fenêtre** :

```powershell
cd "C:\Program Files (x86)\CSR\BlueSuite 2.6.9"
mkdir C:\Temp -Force

# Indispensable avec nos soudures. Valable seulement dans cette fenêtre.
$env:FTDI_PINOUT="hwspi"

.\BlueFlashCmd.exe -trans "SPITRANS=USB SPIPORT=1" -identify
```

La réponse doit finir par `Success`. Ensuite :

```powershell
.\BlueFlashCmd.exe -trans "SPITRANS=USB SPIPORT=1" -dump C:\Temp\bolt-fw-1
.\BlueFlashCmd.exe -trans "SPITRANS=USB SPIPORT=1" -dump C:\Temp\bolt-fw-2
Get-ChildItem C:\Temp\bolt-fw-* | Get-FileHash
```

Les deux `.xpv` doivent avoir la même empreinte, les deux `.xdv` aussi.

## 4. Sauvegarder les réglages (PSKEY) avec PSTool

PSTool ne voit pas le réglage fait dans la fenêtre PowerShell. Il faut l'enregistrer dans Windows :

```powershell
setx FTDI_PINOUT hwspi
```

1. Fermer complètement PSTool, puis le rouvrir.
2. S'il ne détecte rien, importer `misc\spi-set-usb-transport.reg`, fourni avec csr-spi-ftdi, puis le rouvrir.
3. Lancer la détection. Une longue liste apparaît : ne rien modifier.
4. File → Save As, en `.psr`.

`setx` est permanent : il ne sert qu'une fois, mais n'agit pas dans la fenêtre déjà ouverte.

## 5. Terminer

1. Éteindre le MB102, **ouvrir SW**, puis rallumer : le Bolt doit démarrer normalement.
2. Copier les fichiers à deux endroits.

Cette sauvegarde ne couvre que la puce Bluetooth principale. La carte porte aussi deux mémoires flash MXIC, qui ne sont pas copiées :

- **au dos**, une mémoire reliée à la puce « OK Google », qui contient très probablement son programme ;
- **côté bouton**, celle du schéma, qui sert probablement aux mises à jour et peut être vide.

Ces rôles sont déduits de photos et de la lecture du firmware, sans mesure sur la carte. Cette sauvegarde ne suffit donc sans doute pas à restaurer entièrement un Bolt.

## Si ça bloque

| Message | Cause rencontrée | Solution |
|---|---|---|
| `Couldn't find SPI port` | Pilote FTDI encore actif | Refaire l'étape Zadig |
| `invalid control data` | `FTDI_PINOUT` non défini | `$env:FTDI_PINOUT="hwspi"`. Vérifier aussi SW et l'ordre d'allumage |
| `Couldn't open log file` | Journal écrit dans le dossier de BlueSuite | Utiliser `C:\Temp` |
| PSTool ne détecte rien, mais BlueFlashCmd marche | PSTool n'a pas le réglage | `setx FTDI_PINOUT hwspi`, puis rouvrir PSTool |

Pour vérifier le réglage dans la fenêtre : `$env:FTDI_PINOUT` doit afficher `hwspi`.

## À ne pas faire

- Utiliser les commandes d'écriture ou d'effacement de BlueFlash, ou modifier une valeur dans PSTool.
- Alimenter le Bolt en 5 V et en 12 V à la fois.
- Bouger SW quand le Bolt est allumé.
