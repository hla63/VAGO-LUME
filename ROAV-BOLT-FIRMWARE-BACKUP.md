# Roav Bolt firmware backup

[Français](SAUVEGARDE-FIRMWARE-ROAV-BOLT.md)

Procedure followed on 23 December 2026. Read-only: nothing is written to the Bolt. [Wiring diagram](Wiring-Roav-Bolt-SeenGreat.png).

## The key point: `FTDI_PINOUT=hwspi`

Our wires are not soldered to the pins the driver uses by default. **We did not redo the soldering: we changed the driver setting in PowerShell instead.**

| Bolt pad | Driver default pinout | **Our soldering (`hwspi`)** |
|---|---|---|
| CSN | DTR | **CTS** |
| CLK | RTS | **TXD** |
| MOSI | RI | **RXD** |
| MISO | DSR | **RTS** |

In both cases, GND goes to GND, and TEST goes to VCCIO through switch SW.

- Without this setting, the adapter is found but the chip does not answer: `Unable to start read (invalid control data)`.
- According to its documentation, the driver mainly intends `hwspi` for other FTDI chips. It worked on this FT232RL module.
- If the wires are ever re-soldered to DTR, RTS, RI and DSR, this setting must be removed.

## 1. Prepare the PC (once only)

1. Install BlueSuite 2.6.9.
2. Download csr-spi-ftdi (0.5.3 was used): https://github.com/lorf/csr-spi-ftdi/releases/latest
3. In the BlueSuite folder, rename `usbspi.dll` to `usbspi.dll.bak`, then copy the 32-bit one from csr-spi-ftdi in its place.
4. Plug in the SeenGreat and run Zadig (https://zadig.akeo.ie) as administrator: Options → List All Devices → FT232R USB UART → libusbK → Replace Driver. Unplug the module, then plug it back in.

## 2. Power up in the right order

1. With everything off, wire it as shown in the [wiring diagram](Wiring-Roav-Bolt-SeenGreat.png). Set the SeenGreat selector to **3.3 V**.
2. Common ground: MB102 GND and SeenGreat GND must beep in continuity mode.
3. Before connecting the Bolt, check that the MB102 outputs 5 V (mains adapter set to 9 V, center positive).
4. **Close SW** (TEST connected to VCCIO).
5. Plug the SeenGreat into the PC, then switch on the MB102.

## 3. Set the pinout in PowerShell, then back up the flash

Run everything in **the same window**:

```powershell
cd "C:\Program Files (x86)\CSR\BlueSuite 2.6.9"
mkdir C:\Temp -Force

# Required with our soldering. Only valid in this window.
$env:FTDI_PINOUT="hwspi"

.\BlueFlashCmd.exe -trans "SPITRANS=USB SPIPORT=1" -identify
```

The output must end with `Success`. Then:

```powershell
.\BlueFlashCmd.exe -trans "SPITRANS=USB SPIPORT=1" -dump C:\Temp\bolt-fw-1
.\BlueFlashCmd.exe -trans "SPITRANS=USB SPIPORT=1" -dump C:\Temp\bolt-fw-2
Get-ChildItem C:\Temp\bolt-fw-* | Get-FileHash
```

Both `.xpv` files must have the same hash, and so must both `.xdv` files.

## 4. Back up the settings (PSKEYs) with PSTool

PSTool does not see the setting made in the PowerShell window. It has to be saved in Windows:

```powershell
setx FTDI_PINOUT hwspi
```

1. Close PSTool completely, then reopen it.
2. If it detects nothing, import `misc\spi-set-usb-transport.reg`, supplied with csr-spi-ftdi, then reopen it.
3. Run the detection. A long list appears: do not change anything.
4. File → Save As, as `.psr`.

`setx` is permanent: it is only needed once, but it does not affect the window that is already open.

## 5. Finish

1. Switch off the MB102, **open SW**, then switch it back on: the Bolt must start normally.
2. Copy the files to two separate places.

This backup covers the main Bluetooth chip only. The board also carries two MXIC flash memories, which are not copied:

- **on the back**, one connected to the "OK Google" chip, which very probably holds its program;
- **on the button side**, the one shown in the diagram, which is probably used for updates and may be empty.

These roles are inferred from photos and from reading the firmware, not measured on the board. This backup is therefore probably not enough to restore a Bolt completely.

## Troubleshooting

| Message | Cause we found | Fix |
|---|---|---|
| `Couldn't find SPI port` | FTDI driver still active | Redo the Zadig step |
| `invalid control data` | `FTDI_PINOUT` not set | `$env:FTDI_PINOUT="hwspi"`. Also check SW and the power-up order |
| `Couldn't open log file` | Log written to the BlueSuite folder | Use `C:\Temp` |
| PSTool detects nothing, but BlueFlashCmd works | PSTool does not have the setting | `setx FTDI_PINOUT hwspi`, then reopen PSTool |

To check the setting in the current window: `$env:FTDI_PINOUT` must print `hwspi`.

## Do not

- Use the BlueFlash write or erase commands, or change any value in PSTool.
- Power the Bolt from 5 V and 12 V at the same time.
- Move SW while the Bolt is powered.
