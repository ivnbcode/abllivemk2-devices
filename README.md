# OMNI-TOUCH MkII (`v2.0.0`) — Omnichord Nativo Pro para Android

Aplicación nativa de Android (**Kotlin puro + AudioTrack PCM de baja latencia + Canvas multitouch + MIDI bidireccional BLE/USB**) inspirada en el **Suzuki Omnichord (OM-27 / OM-84)**, diseñada para teléfonos y tablets Android (`API 21 – Android 15 / SDK 35`).

Funciona como **instrumento autónomo de ultra-baja latencia con grabador WAV estéreo**, y como **estación MIDI bidireccional** (transmite notas, CC, Pitch Bend y MIDI Clock a **Ableton Live / DAWs**, y detecta acordes en tiempo real desde teclados MIDI USB-OTG o BLE), manteniendo **0 dependencias externas en runtime** y un APK ultracompacto (**< 100 KB**).

---

## Instalación rápida (APK listo para usar)

1. Descarga [**`OMNI-TOUCH_MkII_Android.apk`**](./OMNI-TOUCH_MkII_Android.apk) en tu teléfono o tablet Android (**Android 5.0 / API 21 hasta Android 15 / API 35**).
2. Instala el paquete `com.omnilab.touch` y disfruta de actualizaciones bajo demanda desde **`MENÚ` → `⚙ APP` → `Buscar actualización`**.

---

## Arquitectura y estructura del proyecto

```text
├── OMNI-TOUCH_MkII_Android.apk                     # APK Release minificado y firmado (v2.0.0)
├── version.json                                    # Manifiesto para el actualizador dentro de la app
├── build.gradle.kts                                # Configuración Gradle raíz (AGP 8.2.2, Kotlin 1.9.22)
├── settings.gradle.kts                             # Proyecto Gradle OmniTouchAndroid (:app)
├── gradle.properties                               # Configuración multiplataforma Gradle + SDK 35
├── gradlew / gradlew.bat                           # Gradle Wrapper 8.5
├── .github/workflows/
│   ├── android-ci.yml                              # CI: pruebas unitarias, Android Lint y APK Debug/Release
│   └── release.yml                                 # Publicación automática de GitHub Release en tags v*.*.*
└── app/
    ├── build.gradle.kts                            # minSdk 21, targetSdk/compileSdk 35, 0 deps runtime
    ├── proguard-rules.pro                          # Optimización R8/ProGuard
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml                 # Fullscreen inmersivo, permisos BLE MIDI e INTERNET
        │   ├── res/
        │   │   ├── drawable/ic_launcher.xml        # Ícono vectorial (API 21–25)
        │   │   ├── drawable/ic_launcher_background.xml
        │   │   ├── drawable/ic_launcher_foreground.xml
        │   │   └── drawable-v26/ic_launcher.xml    # Adaptive Icon nativo (Android 8–15)
        │   └── java/com/omnilab/touch/
        │       ├── MainActivity.kt                 # Ciclo de vida, protección audífonos, permisos BLE y WAV
        │       ├── audio/
        │       │   ├── MusicTheory.kt              # 96 acordes, transposición, Auto-Bass y detector MIDI
        │       │   ├── OmnichordSynthEngine.kt     # Motor DSP PCM (4 voces, Auto-Bass, Pitch Bend, reposo DSP)
        │       │   └── WavRecorder.kt              # Grabador WAV 16-bit estéreo sin bloqueo (MediaStore)
        │       ├── midi/
        │       │   └── MidiOutputEngine.kt         # BLE MIDI 1.0 + USB MIDI bidireccional (IN/OUT, CC, Clock)
        │       ├── update/
        │       │   └── AppUpdateChecker.kt         # Verificador de actualizaciones in-app (GitHub)
        │       └── ui/
        │           ├── OmnichordTheme.kt           # 3 temas visuales (Dark Studio, OM-84 Vintage, Stage)
        │           └── OmnichordInstrumentView.kt  # Canvas multitouch (10 dedos), 4 bancos y panel de 4 pestañas
        └── test/java/com/omnilab/touch/
            ├── audio/MusicTheoryTest.kt            # Tests de teoría, transposición, Auto-Bass y detección MIDI
            ├── audio/WavRecorderTest.kt            # Tests de cabecera RIFF/WAVE PCM 16-bit estéreo
            ├── midi/MidiProtocolTest.kt            # Tests de Pitch Bend 14-bit y parser BLE MIDI 1.0
            └── update/AppUpdateCheckerTest.kt      # Tests de manifiesto y comparador semántico de versiones
```

---

## Características completas (`v2.0.0`)

### 1. Motor de Síntesis PCM y Expresividad Pro
- **4 Voces / Timbres *Sonic Strings***: `OM-84 HARP`, `CELESTA`, `ANALOG PAD` y `8-BIT CHIP`.
- **Auto-Bass OM-84 sincronizado**: línea de bajo analógica (*walking / octave bass*) ligada a los 5 ritmos (`ROCK`, `BOSSA`, `DISCO`, `WALTZ`, `SLOW`) con reinicio exacto en el tiempo `1` y deslizador de **Volumen de Ritmo**.
- **Transposición global (`-6` a `+6` semitonos)** y **Octava Base (`OCT 2–4`)**.
- **Pitch Bend táctil horizontal (±2 ST)**: desliza horizontalmente sobre el *Strumplate* para aplicar vibrato o *pitch bend* continuo tanto al sintetizador interno como por MIDI.
- **Auto-Strum (`↑ SUBIR`, `↓ BAJAR`, `⇅ ALT`, `🎲 RND`)** + **Arpegiador sincronizado al BPM (`1/8`, `1/16`)** + botón **`⏹ STOP`** instantáneo.
- **Grabador interno a WAV 16-bit estéreo**: captura sin bloqueos (`0 GC` en el hilo de audio) guardando directamente en `Music/OMNI-TOUCH/` sin pedir permisos de almacenamiento.
- **Reposo automático DSP** tras la cola de efectos y **silencio automático** al desconectar audífonos (`ACTION_AUDIO_BECOMING_NOISY`).

### 2. Integración MIDI / DAW Bidireccional (BLE + USB)
- **Entrada MIDI (USB-OTG y BLE MIDI)**: conecta un teclado MIDI (como **Arturia MiniLab MkII**) para detectar acordes en tiempo real mientras rasgueas las *Sonic Strings* en pantalla.
- **Salida BLE MIDI 1.0 y USB MIDI** con **canales configurables (`CH 1–16`)** para Arpa y Acorde, envío de **`CC 64` (Sustain)**, **`CC 74` (Brillo/Cutoff)**, **Pitch Bend 14-bit**, **MIDI Clock (`24 PPQN`)**, modo **`SOLO MIDI (0% CPU)`**, indicador **LED de actividad MIDI** y **`MIDI PANIC (CC 123)`**.

### 3. Ergonomía, Temas y Actualización In-App
- **4 Bancos × 8 Pads (32 memorias rápidas)** persistidas (`B1–B4`) + matriz de 48/96 acordes en Círculo de Quintas + **respuesta háptica** opcional.
- **3 Temas visuales**: `DARK STUDIO`, `OM-84 VINTAGE` (crema clásico 1984) y `STAGE CONTRAST` (alto contraste OLED para escenario).
- **Actualizador integrado (`MENÚ` → `⚙ APP`)**: consulta `version.json` y *GitHub Releases* bajo demanda y descarga el nuevo APK directamente.

---

## Compilación y pruebas desde código fuente

Requisitos: **JDK 17+** y **Android SDK (API 35)**.

```bash
# Pruebas unitarias + Android Lint
./gradlew testDebugUnitTest lintDebug

# Compilar APKs Debug y Release
./gradlew assembleDebug assembleRelease
```

El APK release firmado se genera en `app/build/outputs/apk/release/app-release.apk`.
