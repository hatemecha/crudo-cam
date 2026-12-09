# CrudoCam

[English](README.en.md)

Cámara Android experimental: captura una sola exposición RAW y la revela con un pipeline propio. Si el dispositivo no expone un RAW utilizable, usa `YUV_420_888` después del ISP y lo marca como modo `ISP` en la interfaz y en los metadatos.

La procedencia de cada imagen es explícita. El proyecto no implementa HDR, multiframe, reducción de ruido propia, sharpening, filtros, modo belleza ni mejoras por IA. O sea, se saltea todo lo que suelen hacer las cámaras de Android modernas.

## Estado

Prototipo técnico. El fallback YUV fue probado en un Motorola moto g24. Las rutas `RAW_SENSOR`, `RAW10`, `RAW12` y `RAW14` tienen implementación y pruebas automatizadas, pero no fueron validadas de punta a punta en un teléfono con RAW compatible.

No hay versión firmada ni publicación en tiendas. Los APK de este repositorio son builds de desarrollo. Antes de leer una prueba automatizada como compatibilidad real, revisá [el estado verificado](docs/VERIFIED_STATUS.md).

## ¿Qué hace?

- Abre la cámara trasera principal a 1× y permite cambiar a una frontal RGB.
- Prioriza `RAW_SENSOR`, `RAW10`, `RAW12` y `RAW14`, en ese orden.
- Usa `YUV_420_888` como fallback y lo identifica como `ISP`.
- Guarda una sola exposición final por pulsación; el precapture solo mide AE/AWB.
- Mantiene la sesión Camera2 abierta para varias capturas.
- Procesa y guarda JPEG en `Pictures/CrudoCam` mediante MediaStore.
- Incluye galería, visor con zoom, compartir y eliminar.
- Configura cuadrícula, nivel, botones de volumen, resolución, calidad JPEG, sonido, vibración, galería, geolocalización y accesibilidad.

## Requisitos

- Android 10 o posterior (`minSdk 29`).
- Al menos una cámara utilizable y permiso de cámara.
- Memoria suficiente para copiar y procesar una captura completa.

El acceso RAW depende de lo que publique la HAL Camera2 de cada equipo. Instalar la app no garantiza la ruta RAW.

## Compilación

Requiere JDK 17 y Android SDK Platform 37, con `local.properties` o `ANDROID_HOME` configurados.

```bash
./gradlew test
./gradlew :app:lintProdDebug
./gradlew :app:assembleDevDebug :app:assembleProdDebug
```

En Windows usá `gradlew.bat`. Los APK quedan en `app/build/outputs/apk/`.

No hay configuración de firma para releases. Para distribuir un APK propio hay que agregar una clave fuera del repositorio.

## Probar en hardware

Las pruebas JVM no ejercitan la HAL, el sensor ni el ISP. Usá la variante `dev` y seguí el [protocolo de validación física](docs/DEVICE_VALIDATION.md). Una ruta no está validada por hardware solo porque pasaron los tests con fixtures.

## Arquitectura

`:core-model` (frames, metadatos, procedencia), `:camera` (Camera2, selección de endpoint, 3A), `:pipeline` (RAW/YUV a RGB8), `:storage` (JPEG, EXIF, MediaStore), `:app` (UI Compose) y `:tools:device-probe`. Detalle en [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Límites conocidos

- RAW no está validado físicamente de punta a punta.
- El color depende de metadatos que algunos fabricantes omiten.
- No se genera DNG para formatos packed RAW.
- No hay HDR, modo noche, captura multiframe ni procesamiento por NDK.
- No hay builds release reproducibles o firmados.
- La compatibilidad real se comprueba por modelo de teléfono.

## Privacidad

Sin permiso de Internet, cuentas, nube, publicidad ni telemetría. Las preferencias, el catálogo y los diagnósticos quedan en el almacenamiento privado de la app; los JPEG finales, en `Pictures/CrudoCam`. La geolocalización está desactivada por defecto y, si se activa, escribe coordenadas EXIF en el JPEG.

## Licencia

Copyright 2026 Gabriel Romero. [Apache License 2.0](LICENSE).
