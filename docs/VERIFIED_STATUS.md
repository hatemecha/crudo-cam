# Estado verificado y límites

Última actualización: 28 de julio de 2026.

## Verificado físicamente

Motorola moto g24, Android 14, firmware `UTAS34.82-126-4/82-126-4`:

- HAL Camera2 `FULL` sin capability RAW ni `RAW_SENSOR`;
- selección correcta de `DEGRADED_YUV_OEM`;
- dos capturas `YUV_420_888` 2400×1080 emparejadas por timestamp;
- JPEG visibles/compartibles y orientación correcta;
- bundles con hashes distintos y trazables;
- tiempos observados 2,94 s y 2,87 s;
- heap pico observado 20,8 MiB y 45,4 MiB con memory class de 256 MiB.

El 28 de julio de 2026 también se validó por ADB el build `prodDebug` actual en el mismo equipo:

- solicitud y concesión del permiso de cámara;
- arranque de Camera2 y fallback `ISP` sin bloqueo al rotar;
- una captura YUV/ISP guardada como JPEG en `Pictures/CrudoCam`;
- feedback de trabajo activo, miniatura y galería adaptable;
- visor, zoom, compartir, abrir y diálogo de eliminación;
- persistencia de galería, visor y configuración durante cambios de orientación;
- eliminación del JPEG de prueba tanto de MediaStore como del almacenamiento público;
- prueba instrumentada conectada y ausencia de crash, ANR u OOM de la aplicación en el recorrido.

La reinstalación conserva JPEG públicos de versiones anteriores, pero Android no los atribuye a la
nueva instalación. Por eso no reaparecen en la galería interna sin un permiso amplio de lectura de
imágenes, que CrudoCam no solicita.

## Implementado y cubierto por tests

- remapeo black level dinámico/estático para RGGB, GRBG, GBRG y BGGR;
- RAW_SENSOR canónico y unpack bit-exacto RAW10/RAW12/RAW14 con row padding;
- crop/rowStride/pixelStride/byte order y fase CFA con offset impar;
- lens shading con pixel array, pre-correction active array, crop y offset;
- demosaic bilinear, bordes y cuatro CFA;
- WB por frame, color transform por frame y fallback de matrices validado;
- eliminación de exposición adaptativa posterior;
- reducción de área lineal con patrón de alta frecuencia;
- determinismo para entrada/configuración idénticas;
- timestamp pairing y rechazo de 3A stale;
- selección main 1× antes de priorizar RAW;
- invariantes de procedencia RAW/YUV;
- YUV de tres planos, strides, dataspace/rango y controles solicitados/reportados;
- framing 4:3, orientación y estado de múltiples capturas.
- tracker acotado: orden, rechazo explícito, estados simultáneos y fallo aislado;
- catálogo JSON: inserción, actualización, persistencia, backup ante corrupción y eliminación;
- filtrado exacto de `Pictures/CrudoCam`;
- política de decodificación del visor, orden compartido y selección estable tras eliminar;
- reutilización 3A convergida dentro de una ventana conservadora de 650 ms.
- selección independiente trasera/frontal y descarte de depth/NIR frontal;
- facing y política de flash tipados;
- orientación BACK/FRONT con sensores 90/270 y las cuatro rotaciones;
- espejo de píxeles, FIFO explícito, snapshots y coordinación de screen flash;
- migración tolerante del catálogo con facing, flash y espejo.

“Cubierto por tests” no equivale a validación de HAL ni calidad colorimétrica real.

## Implementado, pendiente de hardware

- `RAW_SENSOR → pipeline propio → JPEG`;
- `RAW10`, `RAW12` y `RAW14` desde un `ImageReader` real;
- color dinámico `COLOR_CORRECTION_TRANSFORM` en RAW físico;
- geometría de shading en sensores con offsets/crops reales;
- freeze manual de 3A en HAL que anuncie las capabilities;
- repeated capture sin reconstruir sesión;
- múltiples pulsaciones y concurrencia prolongada en hardware;
- controles YUV solicitados y valores devueltos por distintos OEM.
- flash físico Off/Auto/On y estado `FLASH_STATE`;
- cambio trasera/frontal con RAW o YUV;
- flash de pantalla, brillo, AE externo y restauración;
- orientación y espejo frontal reales.

La revisión del 29 de julio de 2026 corrigió una carrera donde la destrucción de un preview antiguo
podía cerrar la sesión de cámara recién abierta. En el Moto g24, una selfie YUV de 2560×1920 pasó de
5,57 s combinados de conversión y rotación a 1,24 s en una sola pasada; el pico de heap bajó de
71 MB a 36 MB. La captura completa observada desde el toque hasta catálogo completado fue 3,3 s.

RAW14 existe desde API 37; no hay dispositivo físico validado para esa ruta.

## No soportado

- decoder universal de `RAW_PRIVATE`;
- bypass garantizado de ISP/HAL;
- RAW mediante root, hooking, ROM o exploits;
- selección ultrawide/tele, HDR, multi-frame o night mode.

## Afirmaciones prohibidas

- “RAW funciona en hardware” antes del protocolo;
- “CrudoCam evita el ISP en todos los teléfonos”;
- “YUV es RAW”;
- “pedir OFF elimina todo procesamiento OEM”;
- “RAW_PRIVATE es portable”.

La afirmación válida para el Moto g24 sigue siendo: CrudoCam recibe YUV ya procesado por el ISP,
lo copia y registra, convierte a RGB, rota y codifica el JPEG por cuenta propia.

Los botones de volumen, el swipe entre varias fotografías, tamaños de fuente extremos y la
concurrencia prolongada Camera2/pipeline de esta iteración todavía no se consideran validados
físicamente.

## Iteración Camera2 y pipeline del 29 de julio de 2026

Verificado por inspección y tests JVM, no por una nueva captura física:

- el overlay de flash de pantalla ya no condiciona la composición de `CameraViewport`;
- el acknowledgement espera dos frames de Compose y la restauración produce un resultado separado;
- `forceRestore` cancela adquisición no iniciada y los trabajos terminan `CANCELLED`, no activos;
- Auto/On/screen confirman AE mode, etiquetan el request precapture y usan el resultado de ese
  request como frontera causal;
- preview frontal reflejado y output reflejado son decisiones independientes;
- la ruta RAW optimizada escribe orientación/espejo directamente en el único RGB8 final;
- packed RAW dejó de asignar un `IntArray(4)` por grupo;
- endian se resuelve una vez y lens shading precomputa geometría por captura.

Benchmark JVM local en Temurin 17.0.19, Windows, 16 procesadores lógicos; fixture generado, sin
JPEG ni Camera2:

| Fixture | Warmup/iteraciones | Implementación | p50 | p90 | Heap observado | SHA/diferencia |
|---|---:|---|---:|---:|---:|---|
| RAW 64×48 RGGB | 5/25 | reference/pow | 1,558 ms | 2,048 ms | 19,8 MiB | `77594734…644`, oráculo |
| RAW 64×48 RGGB | 5/25 | optimized/thresholds | 0,780 ms | 1,870 ms | 20,9 MiB | mismo SHA, 0 canales |
| RAW simulado 4000×3000 RGGB, giro final 90° | 1/5 | reference/pow | 1938,330 ms | 2065,418 ms | 180,3 MiB | `cce6d6ec…3d4`, oráculo |
| RAW simulado 4000×3000 RGGB, giro final 90° | 1/5 | optimized/thresholds | 1858,101 ms | 1961,161 ms | 137,2 MiB | mismo SHA, 0 canales |
| RAW simulado 8000×6000 GBRG, shading/giro/espejo | 0/1 | reference/pow | 8963,931 ms | 8963,931 ms | 203,2 MiB | `8f620639…dd6`, oráculo |
| RAW simulado 8000×6000 GBRG, shading/giro/espejo | 0/1 | optimized/thresholds | 6504,235 ms | 6504,235 ms | 203,2 MiB | mismo SHA, 0 canales |

“Heap observado” es el máximo de `totalMemory-freeMemory` muestreado al final de cada iteración y
depende del momento del GC; el estimado estructural de buffers es el dato reproducible de memoria.

En 12 MP, p50 bajó 4,1 % y p90 5,0 % en esta muestra corta; el estimado de buffers RGB bajó de
72.000.024 a 36.000.024 bytes y el heap observado bajó 23,9 %. Se conserva la implementación
optimizada por la reducción determinista de una pasada/buffer completo, presión de heap y tiempo,
sin afirmar una aceleración universal. La salida fue byte a byte idéntica en todas las
combinaciones automatizadas de CFA, shading, escala, dimensiones pares/impares, facing, giro y
espejo.

En la ejecución exportada de exactitud, `pow()` para un millón de transferencias sRGB midió
21,210 ms. Producción usa una tabla inmutable
de 255 umbrales inversos en los puntos de redondeo RGB8; son ocho comparaciones acotadas por canal,
no una aproximación interpolada. Se comparó todo el dominio lineal de 16 bits y los valores
`nextDown/exacto/nextUp` de cada frontera: error máximo 0 LSB y 0 canales distintos. En esa misma
ejecución, los umbrales tardaron 9,871 ms. El oráculo mantiene `pow()`. En la ejecución 48 MP,
un millón de conversiones por umbrales midió 7,821 ms frente a 15,376 ms con `pow()`. No se
habilitó paralelismo ni pool: ambos necesitan medición Android y ownership de Bitmap/JPEG;
producción mantiene una fotografía pesada y un worker RAW serial.

ADB estaba instalado pero no listó dispositivos. Flash físico, screen flash real, orientación
frontal y RAW en HAL siguen pendientes de revalidación física; estos resultados no validan RAW de
hardware.
