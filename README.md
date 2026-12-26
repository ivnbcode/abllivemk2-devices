# OMNI-TOUCH MkII — Omnichord Nativo para Android

Aplicación nativa de Android (**Kotlin puro + AudioTrack PCM de baja latencia + Canvas multitouch + BLE/USB MIDI**) inspirada en el **Suzuki Omnichord (OM-27 / OM-84)**, diseñada para teléfonos y tablets Android.

Funciona tanto como **instrumento autónomo de ultra-baja latencia** como **controlador MIDI inalámbrico (Bluetooth LE MIDI) y USB MIDI** para **Ableton Live** y otros DAWs, manteniendo un APK ultracompacto (**~61 KB**) y cero asignaciones de memoria (`0 GC`) en los hilos críticos de audio y MIDI.

---

## Instalación rápida (APK listo para usar)

1. Descarga [**`OMNI-TOUCH_MkII_Android.apk`**](./OMNI-TOUCH_MkII_Android.apk) en tu teléfono o tablet Android (**Android 5.0 / API 21 en adelante**).
2. Permite la instalación desde orígenes desconocidos si Android lo solicita e instala el paquete `com.omnilab.touch`.

---

## Arquitectura y estructura del proyecto

```text
├── OMNI-TOUCH_MkII_Android.apk                 # APK Release minificado y firmado listo para instalar (v1.2.0)
├── version.json                                # Manifiesto de versión para el actualizador dentro de la app
├── build.gradle.kts                            # Configuración Gradle raíz (AGP 8.2.2, Kotlin 1.9.22)
├── settings.gradle.kts                         # Proyecto Gradle OmniTouchAndroid (:app)
├── gradle.properties                           # Parámetros multiplataforma de Gradle/Android
├── gradlew / gradlew.bat                       # Gradle Wrapper 8.5
├── .github/workflows/android-ci.yml            # CI en GitHub Actions (tests + build Debug/Release)
└── app/
    ├── build.gradle.kts                        # SDK 21..34, R8 minify + shrinkResources, 0 dependencias runtime
    ├── proguard-rules.pro                      # Reglas de optimización R8/ProGuard
    └── src/
        ├── main/
        │   ├── AndroidManifest.xml             # Fullscreen inmersivo, permisos BLE MIDI, INTERNET y features hardware
        │   ├── res/drawable/ic_launcher.xml    # Ícono vectorial hardware Omnichord
        │   └── java/com/omnilab/touch/
        │       ├── MainActivity.kt             # Ciclo de vida, fullscreen, permisos BLE, protección de audífonos y rotación
        │       ├── audio/
        │       │   ├── MusicTheory.kt          # Círculo de quintas, 96 acordes, frecuencias MIDI y 16 cuerdas
        │       │   └── OmnichordSynthEngine.kt # Motor DSP PCM (4 voces, órgano, ritmos OM-84, chorus, reverb, reposo DSP)
        │       ├── midi/
        │       │   └── MidiOutputEngine.kt     # Servidor periférico BLE MIDI 1.0 + salida nativa USB MIDI
        │       ├── update/
        │       │   └── AppUpdateChecker.kt     # Verificador de actualizaciones in-app (version.json + GitHub Releases)
        │       └── ui/
        │           └── OmnichordInstrumentView.kt # Interfaz Canvas multitouch (10 dedos) + panel Síntesis/MIDI/App
        └── test/java/com/omnilab/touch/
            ├── audio/MusicTheoryTest.kt        # Pruebas unitarias de teoría musical, acordes y Sonic Strings
            └── update/AppUpdateCheckerTest.kt  # Pruebas unitarias del parser y comparador de versiones in-app
```

---

## Características principales (`v1.2.0`)

### 1. Motor de síntesis PCM en tiempo real (`OmnichordSynthEngine.kt`)
- **Hilo de audio dedicado** con prioridad `THREAD_PRIORITY_URGENT_AUDIO` y `AudioTrack` en modo `PERFORMANCE_MODE_LOW_LATENCY` (API 26+).
- **Zero-GC + reposo automático DSP**: arreglos primitivos preasignados, 5 tablas de onda de 2048 muestras (`harp`, `chime`, `organ`, `sine`, `chip`) y suspensión automática de Chorus/Reverb cuando termina la cola de silencio.
- **4 Voces / Timbres para las 16 cuerdas (*Sonic Strings*)**: `OM-84 HARP`, `CELESTA`, `ANALOG PAD` y `8-BIT CHIP`, seleccionables en vivo y persistidas.
- **Órgano de acompañamiento (*Chord Hold*)**: 5 voces (sub-bajo + tríada/séptima) con portamento suave, modo `HOLD: FIJO` o `PULSO` y **botón `⏹ STOP` instantáneo**.
- **Caja de ritmos analógica OM-84**: 5 patrones sintetizados matemáticamente (`ROCK`, `BOSSA`, `DISCO`, `WALTZ`, `SLOW`) con reinicio exacto en el tiempo 1 y tempo ajustable (`70–160 BPM`).
- **Efectos integrados y seguridad**: Chorus estéreo BBD, Reverb algorítmica Schroeder, osciloscopio OLED y silencio automático al desconectar audífonos (`ACTION_AUDIO_BECOMING_NOISY`).

### 2. Salida MIDI a Ableton Live / DAWs (`MidiOutputEngine.kt`)
- **Bluetooth Low Energy MIDI 1.0 (`BLE MIDI`)**: servidor GATT periférico estándar (`03B80E5A-EDE8-4B33-A751-6CE34EC4C700`), activable desde **`MIDI` → `ACTIVAR BLUETOOTH BLE MIDI`**.
  - **macOS**: conectar desde *Configuración de Audio MIDI → MIDI Studio → Bluetooth*.
  - **Windows 10/11**: conectar con **MIDIberry** + **loopMIDI** y habilitar la entrada en Ableton Live.
- **USB MIDI nativo (Android 6.0+ / API 23+)**: detección automática y plug-and-play al conectar el cable en modo USB **MIDI**.
- **Ruteo de canales**:
  - **Canal 1 (`CH 1`)**: las 16 cuerdas *Sonic Strings* con velocidad dinámica y *Note Off* sincronizado al *Sustain*.
  - **Canal 2 (`CH 2`, opcional)**: notas del acorde activo (bajo + tríada/séptima).
- **Modo `SOLO MIDI (0% CPU)`**: apaga el sintetizador interno para usar el teléfono exclusivamente como controlador MIDI.
- **Botón `MIDI PANIC`**: envía *Note Off* de notas activas y `CC 123` (*All Notes Off*) en ambos canales.

### 3. Interfaz táctil multitouch y actualización dentro de la app (`OmnichordInstrumentView.kt` + `AppUpdateChecker.kt`)
- **Un único `Canvas` acelerado por hardware**: sin jerarquías pesadas de vistas y con redibujado bajo demanda (0% uso en reposo).
- **Multitouch de hasta 10 dedos** con interpolación de barrido en el *Strumplate* de 16 cuerdas y **respuesta háptica opcional** al cruzar cada cuerda y seleccionar acordes.
- **Matriz en Círculo de Quintas**: 48 acordes visibles por defecto (*Major, Minor, 7th, Maj7*) ampliables a **96 acordes** (`+ACORDES`: *Min7, Dim, Aug, Sus4*) + **8 Pads de Memoria Rápida** programables (`+MEMORIA`) persistidos en `SharedPreferences`.
- **Auto-Strum bidireccional (`↑ SUBIR`, `↓ BAJAR`, `⇅ IDA/VUELTA`)** + botón **`⏹ STOP`** al alcance del pulgar.
- **Actualizador integrado (`SONIDO` → `✨ VOZ / APP`)**: verifica bajo demanda nuevas versiones contra `version.json` y **GitHub Releases**, muestra las novedades y permite descargar el APK actualizado con un toque.

---

## Compilación y pruebas desde código fuente

Requisitos: **JDK 17+** y **Android SDK (API 34)**.

```bash
# Ejecutar pruebas unitarias
./gradlew testDebugUnitTest

# Compilar APK Debug
./gradlew assembleDebug

# Compilar APK Release optimizado y firmado
./gradlew assembleRelease
```

El APK compilado de release se genera en `app/build/outputs/apk/release/app-release.apk`.
