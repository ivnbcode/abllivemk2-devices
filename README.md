# OMNI-TOUCH MkII (`v2.1.0`) — Omnichord Nativo Pro para Android

Aplicación nativa de Android (**Kotlin puro + AudioTrack PCM de baja latencia + Canvas multitouch + MIDI bidireccional BLE/USB**) inspirada en el mítico **Suzuki Omnichord (OM-27 / OM-84)**, diseñada para teléfonos y tablets Android (`Android 5.0 / API 21` hasta `Android 15 / API 35`).

Funciona tanto como **instrumento autónomo con síntesis DSP de ultra-baja latencia, ritmos vintage con Bitcrush/Fuzz y grabador WAV estéreo**, como **controlador y receptor MIDI bidireccional** para **Ableton Live** y teclados USB-OTG/BLE — manteniendo **0 dependencias externas en runtime** y un APK ultracompacto (**< 100 KB**).

---

## Capturas de pantalla y temas visuales

### Tema `OM-84 VINTAGE` (inspirado en el Suzuki Omnichord clásico de 1984)
![OMNI-TOUCH MkII — Tema OM-84 Vintage](./docs/screenshots/omnitouch-vintage-om84.png)

### Tema `DARK STUDIO` (estudio moderno en bronce oscuro y OLED cian)
![OMNI-TOUCH MkII — Tema Dark Studio](./docs/screenshots/omnitouch-dark-studio.png)

### Tema `STAGE CONTRAST` (negro OLED puro y alto contraste para escenario)
![OMNI-TOUCH MkII — Tema Stage Contrast](./docs/screenshots/omnitouch-stage-contrast.png)

---

## Instalación rápida (APK listo para usar)

1. Descarga el APK desde [**Releases de GitHub**](https://github.com/ivnbcode/abllivemk2-devices/releases/latest) o directamente [**`OMNI-TOUCH_MkII_Android.apk`**](./OMNI-TOUCH_MkII_Android.apk).
2. Instala el paquete `com.omnilab.touch` en tu teléfono o tablet Android (`API 21 – 35`).
3. Cuando salgan nuevas versiones, puedes comprobar y descargar la actualización dentro de la app en **`MENÚ` → `⚙ APP` → `Buscar actualización`**.

---

## Características principales (`v2.1.0`)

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

### 2. Integración MIDI / DAW Bidireccional (`MidiOutputEngine.kt`)
- **Entrada MIDI (USB-OTG y BLE MIDI)**: conecta un teclado MIDI externo (p. ej. **Arturia MiniLab MkII**) para detectar acordes en tiempo real mientras rasgueas las *Sonic Strings* en pantalla.
- **Salida BLE MIDI 1.0 y USB MIDI** con **canales configurables (`CH 1–16`)** para Arpa y Acorde, **`CC 64` (Sustain)**, **`CC 74` (Brillo/Cutoff)**, **Pitch Bend 14-bit**, **MIDI Clock (`24 PPQN`)**, modo **`SOLO MIDI (0% CPU)`**, **LED de actividad MIDI** y **`MIDI PANIC (CC 123)`**.

### 3. Ergonomía Multitouch y Actualización In-App
- **4 Bancos × 8 Pads (32 memorias rápidas)** persistidas (`B1–B4`) + matriz en Círculo de Quintas de **48/96 acordes** + **respuesta háptica** opcional.
- **3 Temas visuales** (`OM-84 VINTAGE`, `DARK STUDIO`, `STAGE CONTRAST`) y **layout adaptable** Horizontal/Vertical con cambio instantáneo (`↻`) sin cortar el audio.
- **Actualizador integrado (`AppUpdateChecker.kt`)**: consulta `version.json` y *GitHub Releases* bajo demanda y descarga el nuevo APK con un toque.

---

## Arquitectura del repositorio

```text
├── OMNI-TOUCH_MkII_Android.apk                     # APK Release minificado y firmado (v2.1.0)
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
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml                 # Fullscreen inmersivo, permisos BLE MIDI e INTERNET
        │   ├── res/                                # Adaptive Icon (API 26+) + ícono vectorial (API 21–25)
        │   └── java/com/omnilab/touch/
        │       ├── MainActivity.kt                 # Ciclo de vida, protección audífonos, permisos BLE y WAV
        │       ├── audio/
        │       │   ├── MusicTheory.kt              # 96 acordes, transposición, Auto-Bass y detector MIDI
        │       │   ├── RhythmVintageFx.kt          # Procesador DSP Bitcrush + Analog Fuzz + Crush+Fuzz (0 GC)
        │       │   ├── OmnichordSynthEngine.kt     # Motor DSP PCM en tiempo real (4 voces, ritmos, chorus, reverb)
        │       │   └── WavRecorder.kt              # Grabador WAV 16-bit estéreo sin bloqueo (MediaStore)
        │       ├── midi/
        │       │   └── MidiOutputEngine.kt         # BLE MIDI 1.0 + USB MIDI bidireccional (IN/OUT, CC, Clock)
        │       ├── update/
        │       │   └── AppUpdateChecker.kt         # Verificador de actualizaciones in-app (GitHub)
        │       └── ui/
        │           ├── OmnichordTheme.kt           # 3 paletas visuales (Dark Studio, OM-84 Vintage, Stage)
        │           └── OmnichordInstrumentView.kt  # Canvas multitouch (10 dedos), 4 bancos y panel de 4 pestañas
        └── test/java/com/omnilab/touch/
            ├── audio/MusicTheoryTest.kt            # Tests de teoría, transposición, Auto-Bass y detección MIDI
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
