# Arquitectura

## Dependencias y límites

```text
:app ───────→ :camera ───────→ :core-model
  │               │
  ├────────→ :pipeline ──────→ :core-model
  └────────→ :storage ───────→ :core-model

:tools:device-probe ─────────→ :camera + :storage + :core-model
```

`:pipeline` y `:core-model` son JVM puros. Camera2 copia o desempaqueta los buffers y entrega un
`RawPlane` canónico; el pipeline no conoce `Image`, `Bitmap`, Compose ni MediaStore.

## Procedencia

`SourceProvenance` viaja con endpoint, frame, metadata, salida del pipeline, evidencia y EXIF:

- `OFFICIAL_RAW_SENSOR`;
- `PACKED_RAW10`;
- `PACKED_RAW12`;
- `PACKED_RAW14`;
- `EXPERIMENTAL_VENDOR_RAW` (diagnóstico, sin decoder universal);
- `DEGRADED_YUV_OEM`.

Los modelos rechazan combinaciones como metadata YUV etiquetada RAW o píxeles RAW con metadata de
otra procedencia/timestamp. `CaptureMode` se conserva como clasificación amplia de compatibilidad;
no sustituye la procedencia concreta.

## Selección de cámara

`LensFacing` es tipado. El probe calcula por separado `backEndpoint`, `frontEndpoint` y
`activeEndpoint`. Primero se infiere la cámara principal de cada facing por focal equivalente
cercana a 26 mm y, como
desempate, área de sensor. Después se consideran el endpoint lógico y sus físicos dentro de una
tolerancia de focal de 3 mm; solo dentro de ese grupo se prioriza RAW. Así una ultrawide RAW no
desplaza silenciosamente a una principal YUV. Focal incompleta recibe una penalización y se usa
área como desempate conservador.

Frontales depth-only, NIR, monocromas o secure-only no son endpoints fotográficos. Una frontal RGB
puede resolver a RAW público o YUV/ISP sin cambiar su procedencia.

## Flash, orientación y espejo

`FlashCapturePolicy` separa preferencia, capability, fuente y modo resuelto. Off conserva la
reutilización 3A. Auto/On y screen flash fuerzan un ciclo AE causal; los controllers cancelan
precapture y restauran preview en `finally`. No se usa torch y solo se procesa una exposición.

`ScreenFlashCoordinator` exige acknowledgement del overlay blanco/brillo máximo antes de Camera2
y de la restauración después del resultado. `CameraViewport` permanece compuesto debajo del
overlay; no cambia la generación, no destruye `TextureView` y no detacha la `SurfaceTexture`.
Compose espera dos frames antes del acknowledgement, con timeout defensivo. La restauración
devuelve un `ScreenFlashRestoreResult`: un timeout de presentación fuerza overlay/brillo al estado
seguro, registra warning y no reemplaza un payload ya adquirido. Usa `ON_EXTERNAL_FLASH` cuando la
HAL lo publica.

`CameraOrientation` contiene la fórmula por facing. El preview frontal se refleja horizontalmente
en la matriz del `TextureView`; el JPEG solo se refleja físicamente si el usuario activa el ajuste
opcional. `previewMirrored` y `outputMirrored` viajan por separado. Mirror mode de
`OutputConfiguration` no se usa para el JPEG porque Android documenta que no afecta a
`ImageReader`. Galería y visor abren el JPEG guardado y no aplican otro espejo.

## Captura y 3A

La sesión mantiene preview + un único `ImageReader` still y permanece abierta durante múltiples
fotos. El repeating request solo contiene preview. El still apunta solo a RAW o solo a YUV.

El preview mantiene AF continuo, AE y AWB. Un resultado 3A convergido recibido en los últimos
650 ms puede reutilizarse por el mismo controller/endpoint solo con flash Off. Para Auto/On/screen
se aplica primero el AE mode y se espera un resultado que lo confirme. Después se envía un request
con `PrecaptureRequestTag(captureId, generation)`, se espera el `onCaptureCompleted` de ese request
y su `(frameNumber, SENSOR_TIMESTAMP)` se convierte en frontera causal. La convergencia solo
acepta resultados posteriores en ambos valores. Se aceptan `CONVERGED`, `FLASH_REQUIRED` y
`LOCKED`; `PRECAPTURE` se rechaza y una HAL sin estados necesita tres frames posteriores antes del
fallback limitado. El still usa AE/AWB lock cuando existe. Si la HAL anuncia `MANUAL_SENSOR` o
`MANUAL_POST_PROCESSING` y el resultado contiene todos los valores, se copian exposición, ISO,
frame duration, foco, gains y transform al request still.

Imagen y `TotalCaptureResult` se emparejan exclusivamente por
`Image.timestamp == CaptureResult.SENSOR_TIMESTAMP`. Timeouts y cierre liberan huérfanos.

## Formatos RAW

`RAW_SENSOR` se copia respetando crop, row stride, pixel stride y byte order. RAW10/12/14 tienen
layout público packed y `pixelStride == 0`; `PackedRawDecoder` valida restricciones, ignora padding
de fila y produce palabras little-endian de 16 bits. El SHA corresponde al buffer fuente copiado.

`RAW_PRIVATE` es implementation-dependent según Android. Se enumera, pero no se crea
`ImageReader` de producción ni se inventa decoder.

Solo `RAW_SENSOR` genera DNG dev mediante `DngCreator`; no se publica un DNG vacío o engañoso para
packed RAW.

## Pipeline RAW

```text
RawPlane canónico
→ black/white normalization por canal CFA
→ lens shading en coordenadas pre-correction active array
→ demosaic bilinear
→ WB del CaptureResult (neutral point como fallback)
→ color transform del CaptureResult a sRGB lineal
   └→ matrices DNG estáticas a XYZ D50 como fallback validado
→ reducción area/box en luz lineal cuando supera 12 MP
→ ganancia lineal fija (1,0 por defecto)
→ clamp/gamut implícito de salida
→ transferencia sRGB y escritura RGB8 directa en coordenada final
   (rotación + espejo fusionados)
→ JPEG 95 + EXIF + MediaStore
```

El black level dinámico llega en orden espacial del CFA y se remapea explícitamente a
`[R, G-even-row, G-odd-row, B]`, igual que el estático, para RGGB/GRBG/GBRG/BGGR.

El mapa de shading cubre toda `SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE`, cuyo origen local es
la esquina de ese rectángulo aunque su offset en el pixel array no sea cero. Cada píxel del buffer
se proyecta mediante `rawImageSensorRect`; crop y offsets no alteran la interpolación. Si el mapa
falta, no se inventa corrección y se emite warning.

`COLOR_CORRECTION_GAINS` se aplica al mosaico y `COLOR_CORRECTION_TRANSFORM` del mismo frame es la
ruta primaria sensor RGB → sRGB lineal, de acuerdo con la API. Si falta o es inválida, se usa
forward × inverse(calibration) a XYZ D50 y luego XYZ D50 → sRGB lineal. El fallback conserva la
interpolación estática existente, pero ya no reemplaza metadata dinámica válida.

No existe histograma de autoexposición posterior. La única ganancia global es fija y declarada.
Propiedad contractual:

> Mismo RAW + misma metadata + misma configuración = mismo RGB/JPEG.

La implementación de referencia conserva el antiguo buffer RGB sin orientar y la transformación
posterior como oráculo de tests. Producción (`optimized_serial`) usa un único `ByteArray` RGB final,
un `DoubleArray(3)` reutilizado para muestras y primitivas locales para matriz/sumas; no crea
`DoubleArray`, `Triple` ni lambdas por píxel. El reader resuelve endian una vez. Lens shading
convierte gains a `FloatArray` y precomputa índices/pesos X/Y por captura. La transferencia final
usa una tabla inmutable de 255 umbrales inversos RGB8; el oráculo conserva `pow()` y tests
exhaustivos exigen 0 LSB de error en el dominio lineal de 16 bits y alrededor de cada frontera.

La reducción promedia todos los píxeles demosaiced/colorizados de cada área en luz lineal. No hay
decimation, super-resolution ni reconstrucción.

El encuadre de producto es 4:3. La captura conserva un crop explícito centrado y alineado; el
demosaic calcula la fase CFA con los offsets absolutos, incluidos offsets impares.

Pasadas completas reales de producción RAW: una copia/desempaquetado en `:camera`; una pasada
fusionada demosaic/color/downsample/transfer/orientación en `:pipeline`; una copia RGB→Bitmap por
filas y compresión JPEG en `:storage`. Hash y artefactos dev recorren buffers adicionales. No se
describe este diseño como “una sola pasada” de sensor a JPEG.

## Mapa de buffers y ownership

| Buffer | Tamaño aproximado | Propietario y vida |
|---|---:|---|
| `Image` RAW_SENSOR copiado | rowStride × alto | Camera2 hasta cerrar `Image`; luego `RawPlane` |
| RAW10/12/14 packed | rowStride × alto | callback; coexiste durante unpack |
| RAW packed canónico | 2 × ancho × alto | `RawPlane` hasta terminar pipeline |
| índices shading | ~16 × (ancho + alto) | captura/pipeline; no cruza fotografías |
| RGB8 orientado | 3 × píxeles de salida | pipeline hasta terminar JPEG |
| Bitmap JPEG | 4 × píxeles de salida | encoder; se recicla en `finally` |
| fila ARGB | 4 × ancho | encoder |
| stream + JPEG final | capacidad del stream + bytes JPEG | encoder/MediaStore |

No se añadió pool: con una fotografía pesada a la vez, un pool de 36–144 MB reduciría alguna
asignación pero aumentaría heap retenido y complicaría ownership con Bitmap/JPEG. Packed RAW sigue
coexistiendo temporalmente con el canónico; el unpack ya no crea un `IntArray(4)` por grupo.

## Ruta YUV degradada

```text
Sensor → ISP OEM → YUV_420_888 → conversión YUV/RGB + orientación en una pasada → JPEG
```

La request intenta `EDGE`, `NOISE_REDUCTION`, aberration, shading y hot pixel `OFF`, ZSL falso,
scene mode disabled y una curva sRGB sencilla solo cuando claves y modos existen. El diagnóstico
guarda claves soportadas, valores solicitados y valores reportados. `OFF` es una petición a la HAL,
no evidencia de bypass del ISP.

Los tres planos se copian respetando crop/stride/pixelStride. Dataspace decide BT.601/709/2020 y
rango; rango desconocido usa limitado con warning. Se aplica el mismo crop 4:3 explícito.

## Adquisición, procesamiento y memoria

Una pulsación aceptada crea `CaptureRequestItem` y una entrada de catálogo. `CaptureJobTracker`
mantiene hasta ocho trabajos activos y estados `QUEUED`, `ACQUIRING`, `PROCESSING`, `SAVING`,
`COMPLETED` y `FAILED`.

Los controllers y un mutex serializan Camera2. El mutex se libera inmediatamente después de copiar
RAW/YUV y cerrar `Image`; el pipeline y MediaStore continúan en otro dispatcher limitado a uno.
Un semáforo de dos permisos acota a un payload procesándose y, como máximo, otro adquirido en
espera. `FifoAcquisitionGate` asigna tickets al aceptar pulsaciones. No se ejecutan pipelines RAW
paralelos.

Esta versión no serializa payloads RAW/YUV pendientes a disco ni recupera adquisición tras muerte
del proceso. El límite de dos payloads evita crecimiento sin cota; el catálogo conserva estados y
tolera corrupción mediante backup, pero no puede reanudar píxeles que ya no existen.

## Catálogo, galería y visor

`CaptureCatalogRepository` usa JSON privado, `Mutex`, archivo temporal, rename y backup. Asocia
`captureId`, URI, procedencia y estado. `GalleryMediaStoreRepository` consulta
exclusivamente `Pictures/CrudoCam`, devuelve los más recientes primero y carga thumbnails de
MediaStore.

El visor abre directamente el JPEG de MediaStore, sin usar `loadThumbnail`, con un máximo de
4096 px por lado para mantener zoom útil dentro del memory class del dispositivo. Un pager
horizontal conserva el mismo orden de la cuadrícula y permite pasar a la foto anterior/siguiente;
cada página admite pellizco, doble toque y desplazamiento cuando está ampliada. No se guarda ni se
muestra una copia de `TextureView`: en una cola Camera2 ese frame no tiene asociación fiable con
la adquisición final.

Eliminar borra MediaStore y catálogo. Compartir concede permiso temporal; `ACTION_VIEW`
se reserva para la acción explícita “Abrir con…”.

## UI, lifecycle y variantes

Producción muestra preview, barra inferior respetando safe drawing/navigation bars, shutter,
miniatura, contador y `RAW`/`ISP`. Ambos badges explican honestamente la fuente. El aviso ISP se
acepta una vez. Feedback háptico, flash visual y contador ocurren al aceptar la pulsación, no al
guardar. Los botones de volumen disparan sólo en Camera.

Camera, Gallery y Viewer usan navegación local en la Activity. Al salir de Camera se destruye la
superficie y se libera Camera2. Lo ya copiado puede terminar; solicitudes que aún dependan de la
sesión fallan explícitamente y no cancelan otros trabajos. El capability probe solo se repite al
inicio o en reintento explícito.

Una pulsación larga sobre `RAW`/`ISP` abre Diagnostics sólo en flavor `dev`. Resume endpoint,
tamaños, procedencia, colas, límite de payloads, catálogo, MediaStore, snapshots y errores
recientes; permite compartir el texto técnico y reconciliar entradas huérfanas. Los bundles
DNG/PGM/PNG/JSON existentes siguen siendo dev-only. `prod` no ofrece acceso a Diagnostics.
