<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/logo-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="docs/logo-light.svg" />
  <img src="docs/logo-light.svg" alt="OMNI-TOUCH MkII" height="68" />
</picture>

<p>
  <strong>Omnichord nativo Pro para Android con síntesis DSP de baja latencia, secuenciador de acordes y rasgueos, y MIDI bidireccional.</strong><br />
  Inspirado en el clásico Suzuki OM-27 / OM-84, compilado en Kotlin puro sin dependencias externas.
</p>

<p>
  <a href="https://github.com/ivnbcode/abllivemk2-devices/releases/tag/v2.3.0"><img src="https://img.shields.io/badge/versión-v2.3.0-48F5C8?style=flat&labelColor=2B3038" alt="Versión v2.3.0" /></a>
  <img src="https://img.shields.io/badge/Android-5.0%20–%2015%20(API%2021–35)-3DDC84?style=flat&labelColor=2B3038" alt="Android 5.0 a 15" />
  <img src="https://img.shields.io/badge/stack-Kotlin%201.9%20·%20Android%20SDK-7F52FF?style=flat&labelColor=2B3038" alt="Kotlin y Android SDK" />
  <img src="https://img.shields.io/badge/privacidad-100%25%20Offline%20·%200%20Deps-5A95E8?style=flat&labelColor=2B3038" alt="100% Offline y 0 dependencias" />
</p>

<p>
  <img src="https://img.shields.io/badge/audio-PCM%20DSP%20·%20WAV%2016--bit-E56B38?style=flat&labelColor=2B3038" alt="Audio PCM y WAV 16-bit" />
  <img src="https://img.shields.io/badge/MIDI-BLE%201.0%20%26%20USB--OTG-3B9EFF?style=flat&labelColor=2B3038" alt="BLE y USB MIDI" />
  <img src="https://img.shields.io/badge/secuenciador-4%2F8%20Pasos%20·%207%20Rasgueos-D9A738?style=flat&labelColor=2B3038" alt="Secuenciador de acordes y rasgueos" />
  <img src="https://img.shields.io/badge/APK-~110%20KB-38B5A0?style=flat&labelColor=2B3038" alt="Tamaño APK ~110 KB" />
</p>

<p>
  <a href="#características">Características</a> ·
  <a href="#descarga-e-instalación">Descargar</a> ·
  <a href="#vista-previa">Vista previa</a> ·
  <a href="#cómo-se-usa">Cómo se usa</a> ·
  <a href="#compilación-y-pruebas">Compilar</a>
</p>

</div>

---

**OMNI-TOUCH MkII** convierte cualquier teléfono o tablet Android en un **instrumento Omnichord autónomo** y un **controlador MIDI bidireccional** para tu DAW. Combina un motor **AudioTrack PCM de ultra-baja latencia** (`0 GC` en el hilo de audio), **16 *Sonic Strings* multitouch** con *pitch bend* táctil, **ritmos vintage OM-84 con Bitcrush y Analog Fuzz**, **12 progresiones populares** y un **secuenciador programable de acordes y rasgueos** — todo dentro de un APK de apenas **~110 KB**.

> **Inicio rápido en 10 segundos:** toca **`♫ B1`** para cargar una de las **12 progresiones populares**, abre **`🎼 SEQ`** para programar tus acordes y rasgueos (o importa el banco activo con **`📥 BANCO B1`**) y pulsa **`▶ PLAY SEQ`** mientras rasgueas o grabas en **WAV estéreo**.
>
> **Accesos directos:** [Descargar APK v2.3.0](./OMNI-TOUCH_MkII_Android.apk) · [GitHub Releases](https://github.com/ivnbcode/abllivemk2-devices/releases/latest) · [Manifiesto `version.json`](./version.json) · [Checksum SHA-256](#descarga-e-instalación)

<p align="center">
  <img src="docs/hero-preview.png" alt="OMNI-TOUCH MkII — Vista previa de los 3 temas visuales (OM-84 Vintage, Stage Contrast y Dark Studio)" width="100%" />
</p>

---

## Características

- **Síntesis PCM y *Sonic Strings* (`0 GC`)**: 16 cuerdas polifónicas con panorama estéreo, **4 timbres** (`OM-84 HARP`, `CELESTA`, `ANALOG PAD`, `8-BIT CHIP`), órgano de acompañamiento con *Chord Hold*, chorus BBD, reverb Schroeder, transposición (`-6` a `+6 ST`) y **Pitch Bend táctil horizontal (±2 ST)**.
- **Ritmos vintage OM-84 + Bitcrush / Fuzz**: 5 patrones analógicos (`ROCK`, `BOSSA`, `DISCO`, `WALTZ`, `SLOW`) con **Auto-Bass sincronizado** y procesador DSP vintage (`BITCRUSH`, `FUZZ` asimétrico y `CRUSH+FUZZ`) regulable con **`GRIT RITMO` (`0–100%`)**.
- **Programador / Secuenciador de Acordes y Rasgueos (`🎼 SEQ`)**: crea bucles de **4 u 8 pasos** sincronizados al BPM con edición por paso (raíz, tipo de acorde, duración `1T/2T/4T`, captura **`📌 USAR`**, importación directa **`📥 BANCO B1–B4`**) y **7 patrones de rasgueo** (`HOLD`, `↑ SUBIR`, `↓ BAJAR`, `⇅ VAIVÉN`, `♫ PULSO`, `✦ ARPA 1/8`, `⊘ PAUSA`).
- **Memoria ampliada y 12 Progresiones Populares (`♫ B1`)**: 4 bancos × 8 pads (`32` memorias) con barra táctil más alta (`56dp` teléfono / `70dp` tablet), código de color por familia de acorde, deslizamiento continuo y 12 progresiones listas (*Pop Classic, 50s Doo-Wop, Jazz ii–V–I, Lo-Fi Chill, Synthwave 80s, Andaluza, Bossa Nova, Blues 12-Bar, Canon/Balada, City Pop, Ambient Dream, Cinematic*).
- **MIDI bidireccional BLE 1.0 y USB-OTG**: salida a Ableton Live / DAW con canales configurables (`CH 1–16`), `CC 64` (Sustain), `CC 74` (Brillo), Pitch Bend 14-bit, **MIDI Clock (`24 PPQN`)**, modo **`SOLO MIDI (0% CPU)`** y **entrada MIDI** para detectar acordes desde un teclado externo.
- **Grabación WAV, Háptica Pro y Actualización In-App**: grabador **WAV 16-bit estéreo** directo a `Music/OMNI-TOUCH/`, motor háptico de 3 niveles (`SUAVE`, `MEDIO`, `FUERTE`), 3 temas visuales y **actualizador nativo in-app** con firma persistente (sin desinstalar desde `v2.2.0`).

---

## Descarga e instalación

<p align="left">
  <a href="https://github.com/ivnbcode/abllivemk2-devices/releases/latest">
    <img src="https://img.shields.io/badge/Descargar%20APK-v2.3.0%20(GitHub%20Releases)-48F5C8?style=for-the-badge&logo=android&logoColor=161412&labelColor=2B3038" alt="Descargar OMNI-TOUCH MkII v2.3.0" />
  </a>
</p>

| Campo | Detalle verificado |
| --- | --- |
| **Versión actual** | `v2.3.0` (`versionCode = 7`) |
| **Paquete Android** | `com.omnilab.touch` |
| **Requisitos** | Android `5.0` a `15` (`API 21 – 35`), teléfono o tablet |
| **Archivo APK** | [`OMNI-TOUCH_MkII_Android.apk`](./OMNI-TOUCH_MkII_Android.apk) (`112,915` bytes / `~110 KB`) |
| **SHA-256 (APK)** | `480e24aa817461a7c973fc7a4b282240cc7c1b7563ad62befcc68aae4c31f021` |
| **Actualizaciones** | In-app sin desinstalar desde `MENÚ → ⚙ APP → Buscar actualización` (a partir de `v2.2.0`) |

---

## Vista previa

| `DARK STUDIO` (Predeterminado) | `OM-84 VINTAGE` (Clásico 1984) |
| :---: | :---: |
| ![Tema Dark Studio](docs/screenshots/omnitouch-dark-studio.png) | ![Tema OM-84 Vintage](docs/screenshots/omnitouch-vintage-om84.png) |

<details>
  <summary>Ver tema adicional: <strong>STAGE CONTRAST</strong> (alto contraste para escenario OLED)</summary>
  <br />
  <p align="center">
    <img src="docs/screenshots/omnitouch-stage-contrast.png" alt="OMNI-TOUCH MkII — Tema Stage Contrast" width="100%" />
  </p>
</details>

---

## Cómo se usa

1. **Toca acordes y rasguea**: selecciona un acorde en la matriz (`48` o `96` acordes con **`+ACORDES`**) o desliza por los 8 pads de memoria inferiores; rasguea verticalmente las **16 *Sonic Strings*** a la derecha (desliza horizontalmente para **Pitch Bend ±2 ST**).
2. **Carga progresiones populares**: pulsa **`♫ B1`** en la esquina inferior izquierda para cambiar de banco (`B1–B4`) o cargar con un toque cualquiera de las **12 progresiones populares**. Usa **`+MEM`** para guardar tu acorde activo en cualquier pad.
3. **Programa acordes y rasgueos**: pulsa **`🎼 SEQ`** debajo de las *Sonic Strings*. Selecciona cada paso (`1–8`), ajusta su acorde, duración (`1T/2T/4T`) y rasgueo (`↑`, `↓`, `⇅`, `♫`, `✦`, `HOLD`, `⊘`), o importa todo tu banco con **`📥 BANCO B1`** y pulsa **`▶ PLAY SEQ`**.
4. **Personaliza sonido, ritmos vintage y MIDI**: abre **`MENÚ`** para acceder a las 4 pestañas:
   - **`🎛 SÍNTESIS`**: volumen de arpa/órgano/ritmo/master, sustain, brillo, chorus, reverb, **`GRIT RITMO`**, BPM, octava y transposición.
   - **`📡 MIDI`**: activar BLE MIDI, escanear USB-OTG, elegir canales `CH 1–16`, MIDI Clock, `SOLO MIDI` y `MIDI PANIC`.
   - **`🎵 PRO`**: cambiar voz (`OM-84 HARP` / `CELESTA` / `ANALOG PAD` / `8-BIT CHIP`), Auto-Bass, **`📻 FX RITMO`** (`BITCRUSH` / `FUZZ` / `CRUSH+FUZZ`), modo de Auto-Strum, Arpegiador y **Grabador WAV**.
   - **`⚙ APP`**: tema visual, intensidad háptica (`OFF` / `SUAVE` / `MEDIO` / `FUERTE`) y **actualizador in-app**.

---

## Compilación y pruebas

Requisitos: **JDK 17+** y **Android SDK (API 35)**.

```bash
# Ejecutar pruebas unitarias (26 tests) y Android Lint
./gradlew testDebugUnitTest lintDebug

# Compilar APKs Debug y Release firmado
./gradlew assembleDebug assembleRelease
```

El APK Release firmado se genera en `app/build/outputs/apk/release/app-release.apk`.

<details>
  <summary>Ver arquitectura del repositorio</summary>

```text
├── OMNI-TOUCH_MkII_Android.apk                     # APK Release minificado y firmado (v2.3.0)
├── version.json                                    # Manifiesto de versión para el actualizador in-app
├── docs/
│   ├── logo-dark.svg / logo-light.svg              # Logos horizontales adaptativos (ícono original)
│   ├── hero-preview.png                            # Banner principal 1280×700 con los 3 temas
│   └── screenshots/                                # Capturas de referencia de los 3 temas visuales
├── .github/workflows/
│   ├── android-ci.yml                              # CI: pruebas unitarias, Android Lint y APKs
│   └── release.yml                                 # Publicación automática de GitHub Release en tags v*.*.*
└── app/
    ├── build.gradle.kts                            # minSdk 21, targetSdk/compileSdk 35, 0 deps runtime
    ├── signing/omnitouch-signing.jks               # Certificado persistente para updates sin desinstalar
    └── src/
        ├── main/java/com/omnilab/touch/
        │   ├── MainActivity.kt                     # Ciclo de vida, BLE MIDI, WAV e instalador in-app
        │   ├── audio/
        │   │   ├── MusicTheory.kt                  # 96 acordes, 12 progresiones, Auto-Bass y detector MIDI
        │   │   ├── ChordStrumSequencer.kt          # Secuenciador programable de acordes y rasgueos (4/8 pasos)
        │   │   ├── RhythmVintageFx.kt              # DSP Bitcrush + Analog Fuzz + Crush+Fuzz (0 GC)
        │   │   ├── OmnichordSynthEngine.kt         # Motor DSP PCM (4 voces, ritmos, chorus, reverb)
        │   │   └── WavRecorder.kt                  # Grabador WAV 16-bit estéreo (MediaStore)
        │   ├── midi/MidiOutputEngine.kt            # BLE MIDI 1.0 + USB MIDI bidireccional
        │   ├── update/                             # ApkFileProvider.kt + AppUpdateChecker.kt
        │   └── ui/                                 # HapticFeedbackEngine.kt, OmnichordTheme.kt, OmnichordInstrumentView.kt
        └── test/java/com/omnilab/touch/            # 26 pruebas unitarias (Audio, Sequencer, DSP, WAV, MIDI, Updater)
```

</details>
