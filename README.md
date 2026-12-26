# OMNI-TOUCH MkII (`v2.3.0`) — Omnichord Nativo Pro para Android

Aplicación nativa de Android (**Kotlin puro + AudioTrack PCM de baja latencia + Canvas multitouch + MIDI bidireccional BLE/USB**) inspirada en el mítico **Suzuki Omnichord (OM-27 / OM-84)**, diseñada para teléfonos y tablets Android (`Android 5.0 / API 21` hasta `Android 15 / API 35`).

Funciona tanto como **instrumento autónomo con síntesis DSP de ultra-baja latencia, ritmos vintage con Bitcrush/Fuzz, secuenciador programable de acordes y rasgueos y grabador WAV estéreo**, como **controlador y receptor MIDI bidireccional** para **Ableton Live** y teclados USB-OTG/BLE — manteniendo **0 dependencias externas en runtime** y un APK ultracompacto (**~105 KB**).

---

## Capturas de pantalla y temas visuales

### Tema `OM-84 VINTAGE` (inspirado en el Suzuki Omnichord clásico de 1984)
![OMNI-TOUCH MkII — Tema OM-84 Vintage](./docs/screenshots/omnitouch-vintage-om84.png)

### Tema `DARK STUDIO` (estudio moderno en bronce oscuro y OLED cian)
![OMNI-TOUCH MkII — Tema Dark Studio](./docs/screenshots/omnitouch-dark-studio.png)

### Tema `STAGE CONTRAST` (negro OLED puro y alto contraste para escenario)
![OMNI-TOUCH MkII — Tema Stage Contrast](./docs/screenshots/omnitouch-stage-contrast.png)

---

## Instalación y actualizaciones in-app (sin desinstalar)

1. Descarga el APK desde [**Releases de GitHub**](https://github.com/ivnbcode/abllivemk2-devices/releases/latest) o directamente [**`OMNI-TOUCH_MkII_Android.apk`**](./OMNI-TOUCH_MkII_Android.apk).
2. Instala el paquete `com.omnilab.touch` en tu teléfono o tablet Android (`API 21 – 35`).
3. A partir de **`v2.2.0`**, todos los APK (locales y de GitHub Releases) comparten el mismo certificado de firma persistente y la app descarga e invoca el **instalador nativo de Android directamente desde `MENÚ` → `⚙ APP` → `Buscar actualización`** conservando tus bancos de acordes, secuencias y ajustes sin necesidad de desinstalar.

---

## Características principales (`v2.3.0`)

### 1. Motor de Síntesis PCM y Ritmos Vintage (`OmnichordSynthEngine.kt` + `RhythmVintageFx.kt`)
- **4 Voces / Timbres *Sonic Strings***: `OM-84 HARP`, `CELESTA`, `ANALOG PAD` y `8-BIT CHIP` con 16 cuerdas polifónicas y panorama estéreo.
- **Efecto Vintage en Ritmos y Auto-Bass (`Bitcrush` / `Analog Fuzz` / `Crush+Fuzz`)**:
  - **`BITCRUSH`**: reducción de frecuencia de muestreo (*sample-and-hold*) + cuantización de bits (de 10-bit hasta ~3.2-bit lo-fi) con filtro cálido estilo caja de ritmos ochentera.
  - **`FUZZ`**: saturación analógica asimétrica de transistor/diodo con bloqueador DC y compensación automática de ganancia para un carácter grueso y retro.
  - **`CRUSH+FUZZ`**: combina ambos en cadena para texturas lo-fi / cassette vintage sobre los 5 ritmos OM-84 (`ROCK`, `BOSSA`, `DISCO`, `WALTZ`, `SLOW`) y el **Auto-Bass**.
  - Control directo desde **`MENÚ` → `🎵 PRO` → `📻 FX RITMO`** y deslizador **`GRIT RITMO` (`0–100%`)** en **`🎛 SÍNTESIS`**.
- **Auto-Bass OM-84 sincronizado**: línea de bajo analógica (*walking / octave bass*) ligada al acorde y patrón de ritmo activo, con deslizador de **Volumen de Ritmo** y reinicio exacto en el tiempo `1`.
- **Expresividad y grabación**:
  - **Transposición global (`-6` a `+6` semitonos)**, **Octava Base (`OCT 2–4`)** y **Volumen Master**.
  - **Pitch Bend táctil horizontal (±2 ST)**: desliza horizontalmente sobre el *Strumplate* para vibrato o *pitch bend* continuo.
  - **Auto-Strum (`↑ SUBIR`, `↓ BAJAR`, `⇅ ALT`, `🎲 RND`)**, **Arpegiador sincronizado al BPM (`1/8`, `1/16`)** y botón **`⏹ STOP`** instantáneo.
  - **Grabador WAV 16-bit estéreo sin bloqueos** (`WavRecorder.kt`): guarda directamente en `Music/OMNI-TOUCH/` sin pedir permisos de almacenamiento.
  - **Reposo automático DSP** (`0 GC` en audio) y silencio automático al desconectar audífonos (`ACTION_AUDIO_BECOMING_NOISY`).

### 2. Programador / Secuenciador de Acordes y Rasgueos (`ChordStrumSequencer.kt`)
- Accesible en un toque desde el botón **`🎼 SEQ`** bajo las *Sonic Strings*.
- **Secuencia programable de `4` u `8` pasos** sincronizada al BPM (con ajuste rápido `− BPM +`), reproducción en bucle continuo y guardado automático.
- **Edición individual por paso**: nota raíz (`C–B`), tipo de acorde (los 8 tipos), captura directa del último acorde tocado (`📌 USAR`), duración (`1T`, `2T`, `4T`) y **7 patrones de rasgueo**:
  - `SOLO ACORDE (HOLD)`, `↑ SUBIR`, `↓ BAJAR`, `⇅ VAIVÉN`, `♫ PULSO`, `✦ ARPA 1/8` y `⊘ PAUSA`.
- **Flujo ultrarrápido**: importa en un toque los 8 acordes del banco activo (**`📥 BANCO B1–B4`**), aplica un estilo de rasgueo global a todos los pasos (**`✨ TODOS`**) y escucha cada paso al instante con **`▶ PROBAR PASO`**.

### 3. Integración MIDI / DAW Bidireccional (`MidiOutputEngine.kt`)
- **Entrada MIDI (USB-OTG y BLE MIDI)**: conecta un teclado MIDI externo (p. ej. **Arturia MiniLab MkII**) para detectar acordes en tiempo real mientras rasgueas las *Sonic Strings* en pantalla.
- **Salida BLE MIDI 1.0 y USB MIDI** con **canales configurables (`CH 1–16`)** para Arpa y Acorde, **`CC 64` (Sustain)**, **`CC 74` (Brillo/Cutoff)**, **Pitch Bend 14-bit**, **MIDI Clock (`24 PPQN`)**, modo **`SOLO MIDI (0% CPU)`**, **LED de actividad MIDI** y **`MIDI PANIC (CC 123)`**.

### 4. Ergonomía Multitouch, Progresiones Populares y Háptica Pro
- **Zona de Memoria más amplia y accesible**: barra inferior más alta (`56dp` en teléfono / `70dp` en tablet), pads numerados (`1–8`) con código de color por familia de acorde y deslizamiento continuo entre pads.
- **Selector de 12 Progresiones Populares (`♫ B1`)**: carga con un toque en cualquiera de los 4 bancos (`B1–B4`) progresiones listas para tocar (*Pop Classic, 50s Doo-Wop, Jazz ii–V–I, Lo-Fi Chill, Synthwave 80s, Andaluza, Bossa Nova, Blues 12-Bar, Canon/Balada, City Pop, Ambient Dream, Cinematic*).
- **Motor Háptico Táctil (`HapticFeedbackEngine.kt`)**: 3 niveles de intensidad (`SUAVE`, `MEDIO`, `FUERTE` + `OFF`) con perfiles físicos diferenciados para el rasgueo de cuerdas (sensible a velocidad y registro grave/agudo), pulsación de acordes y acciones críticas (`STOP`, `REC`, `PANIC`).
- **Actualizador nativo integrado (`AppUpdateChecker.kt` + `ApkFileProvider.kt`)**: descarga el APK dentro de la app con barra de progreso y abre el instalador del sistema para actualizar sin desinstalar.

---

## Arquitectura del repositorio

```text
├── OMNI-TOUCH_MkII_Android.apk                     # APK Release minificado y firmado (v2.3.0)
├── version.json                                    # Manifiesto de versión para el actualizador in-app
├── docs/screenshots/                               # Capturas de referencia de los 3 temas visuales
├── build.gradle.kts / settings.gradle.kts          # Configuración Gradle raíz (AGP 8.2.2, Kotlin 1.9.22)
├── gradle.properties / gradlew / gradlew.bat       # Gradle Wrapper 8.5 multiplataforma + SDK 35
├── .github/workflows/
│   ├── android-ci.yml                              # CI: pruebas unitarias, Android Lint y APK Debug/Release
│   └── release.yml                                 # Publicación automática de GitHub Release en tags v*.*.*
└── app/
    ├── build.gradle.kts                            # minSdk 21, targetSdk/compileSdk 35, 0 deps runtime
    ├── proguard-rules.pro                          # Optimización R8/ProGuard
    ├── signing/omnitouch-signing.jks               # Certificado persistente para actualizaciones sin desinstalar
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml                 # Fullscreen inmersivo, BLE MIDI, VIBRATE e instalador in-app
        │   ├── res/                                # Adaptive Icon (API 26+) + ícono vectorial (API 21–25)
        │   └── java/com/omnilab/touch/
        │       ├── MainActivity.kt                 # Ciclo de vida, protección audífonos, BLE, WAV e instalador
        │       ├── audio/
        │       │   ├── MusicTheory.kt              # 96 acordes, 12 progresiones, Auto-Bass y detector MIDI
        │       │   ├── ChordStrumSequencer.kt      # Programador / Secuenciador de acordes y rasgueos (4/8 pasos)
        │       │   ├── RhythmVintageFx.kt          # Procesador DSP Bitcrush + Analog Fuzz + Crush+Fuzz (0 GC)
        │       │   ├── OmnichordSynthEngine.kt     # Motor DSP PCM en tiempo real (4 voces, ritmos, chorus, reverb)
        │       │   └── WavRecorder.kt              # Grabador WAV 16-bit estéreo sin bloqueo (MediaStore)
        │       ├── midi/
        │       │   └── MidiOutputEngine.kt         # BLE MIDI 1.0 + USB MIDI bidireccional (IN/OUT, CC, Clock)
        │       ├── update/
        │       │   ├── ApkFileProvider.kt          # ContentProvider nativo para instalación de APK in-app
        │       │   └── AppUpdateChecker.kt         # Verificador y descargador de actualizaciones in-app
        │       └── ui/
        │           ├── HapticFeedbackEngine.kt     # Motor háptico táctil (Suave/Medio/Fuerte)
        │           ├── OmnichordTheme.kt           # 3 paletas visuales (Dark Studio, OM-84 Vintage, Stage)
        │           └── OmnichordInstrumentView.kt  # Canvas multitouch, 4 bancos, progresiones y secuenciador
        └── test/java/com/omnilab/touch/
            ├── audio/MusicTheoryTest.kt            # Tests de teoría, progresiones, Auto-Bass y detección MIDI
            ├── audio/ChordStrumSequencerTest.kt    # Tests del secuenciador de acordes, rasgueos y serialización
            ├── audio/RhythmVintageFxTest.kt        # Tests DSP de Bitcrush, Analog Fuzz y Crush+Fuzz
            ├── audio/WavRecorderTest.kt            # Tests de cabecera RIFF/WAVE PCM 16-bit estéreo
            ├── midi/MidiProtocolTest.kt            # Tests de Pitch Bend 14-bit y parser BLE MIDI 1.0
            └── update/AppUpdateCheckerTest.kt      # Tests de manifiesto y comparador semántico de versiones
```

---

## Compilación y pruebas desde código fuente

Requisitos: **JDK 17+** y **Android SDK (API 35)**.

```bash
# Ejecutar pruebas unitarias y Android Lint
./gradlew testDebugUnitTest lintDebug

# Compilar APKs Debug y Release
./gradlew assembleDebug assembleRelease
```

El APK release firmado se genera en `app/build/outputs/apk/release/app-release.apk`.
