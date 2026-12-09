# Protocolo de validación física

## 1. Capability probe

1. Instalar `device-probe-debug.apk`.
2. Exportar el reporte antes de capturar.
3. Revisar IDs lógicos/físicos, focales, tamaños, capabilities, request/result keys,
   `RAW_SENSOR`, RAW10/12/14, `RAW_PRIVATE`, YUV, CFA, niveles y matrices.
4. Confirmar endpoints trasero y frontal; la trasera principal aproximada 1× sigue predeterminada.
5. Revisar flash físico, modos AE, precapture, `FLASH_STATE` y strength (API 35+).
5. Si hay `RAW_SENSOR`, validar DNG. Para packed RAW no exigir DNG: exigir buffer, hash, JPEG y
   procedencia correctos. `RAW_PRIVATE` no debe seleccionarse.

Un timeout o rechazo de sesión es evidencia válida y debe conservarse.

## 2. Flash y selfie

1. Probar trasera Off, Auto en luz/oscuridad y On.
2. Confirmar una sola imagen final, ausencia de torch y restauración de 3A.
3. Cambiar a frontal y comprobar RAW/ISP, sensor 90/270 y cuatro rotaciones.
4. Comparar salida reflejada activada/desactivada.
5. Probar flash de pantalla, brillo restaurado y background durante adquisición.
6. Volver a trasera sin repetir el capability probe.

## 3. Flujo cotidiano

Repetir diez veces:

```text
abrir → preview 4:3 → disparar → JPEG → miniatura actualizada → segundo disparo
```

Comprobar:

- no aparece pantalla de éxito;
- el preview permanece activo durante procesamiento;
- no se repite capability discovery entre fotos;
- la miniatura abre la galería interna sin selector externo;
- la cuadrícula solo contiene `Pictures/CrudoCam` y está ordenada por fecha descendente;
- Viewer vuelve a Gallery; Gallery vuelve a Camera;
- compartir concede acceso temporal, eliminar limpia imagen/catálogo y “Abrir con…”
  es la única acción que lanza selector externo;
- el visor muestra el JPEG final con detalle equivalente a abrirlo en la galería del sistema;
- deslizar horizontalmente recorre fotos en el mismo orden que la cuadrícula;
- pellizco y doble toque amplían; con zoom 1×, el gesto horizontal vuelve a cambiar de foto;
- ocho pulsaciones se registran; al llenar la cola, la siguiente se rechaza con mensaje;
- el shutter respeta navegación por gestos/tres botones, portrait, landscape y recortes;
- volumen arriba/abajo dispara solo en Camera;
- foreground/background diez veces libera y reabre cámara;
- retrato, paisaje izquierdo y derecho quedan visualmente orientados;
- el preview representa razonablemente el crop final 4:3.

En YUV, aceptar una vez el aviso ISP y comprobar que no vuelve a ser permanente.
Comprobar también que el badge `ISP` abre su explicación y que el modo RAW siempre se etiqueta
`RAW`.

## 4. Evidencia RAW

Para cada formato disponible:

- `sourceProvenance` exacta;
- `Image.timestamp == SENSOR_TIMESTAMP`;
- resultado 3A posterior al boundary del trigger;
- black levels canónicos y white level del frame;
- pixel array, pre-correction active array y raw image sensor rect;
- shading map presente o warning explícito;
- gains/transform dinámicos o warning de fallback estático;
- hashes fuente, RGB8 y JPEG;
- ISO, exposure, focal, fecha, software y procedencia en EXIF;
- tiempos de 3A, callback, copia/unpack, pipeline, JPEG, MediaStore y total.

Para `RAW_SENSOR`, conservar DNG + JPEG CrudoCam. Revelar el DNG en darktable/RawTherapee y
comparar exposición, WB, color, clipping, CFA, shading y detalle. El revelador externo no es un
golden pixel-perfect.

Para packed RAW, comparar fixtures/metadata y JPEG; DNG queda pendiente de un empaquetador válido,
no se fabrica uno vacío.

## 5. Evidencia YUV

- badge `ISP`;
- `captureMode = DEGRADED_YUV`;
- `sourceProvenance = DEGRADED_YUV_OEM`;
- still target exclusivamente YUV;
- ausencia de DNG/Bayer;
- strides y hashes de los tres planos;
- lista de claves soportadas;
- controles solicitados y valores reportados;
- EXIF que declara paso por ISP.

No inferir que un valor solicitado `OFF` fue obedecido si el resultado no lo reporta; incluso si lo
reporta, no afirmar equivalencia con RAW.

## 6. Escenas

Con trípode cuando sea posible:

- exterior;
- interior cálido y frío;
- baja luz;
- altas luces/contraste;
- piel;
- colores saturados;
- textura fina/moiré;
- carta gris y ColorChecker opcionales;
- pared uniforme para shading.

Comparar captura completa y crop 4:3. Buscar phase Bayer incorrecta, dominantes por black level,
esquinas sobre/subcorregidas, aliasing y clipping.

## 7. Rendimiento y cierre

Después de una captura de calentamiento, medir diez y usar mediana. Objetivo existente: JPEG
publicado ≤ 8 s para salida ≤ 12 MP y heap pico ≤ 45 % de memory class. Primero reducir
allocations/resolución antes de considerar NDK/SIMD.

La ruta RAW solo se declara validada cuando un teléfono repite:

```text
shutter
→ una captura pública RAW
→ resultado timestamp-matched
→ copia/unpack + hash
→ RGB8 propio
→ JPEG compartible
→ siguiente captura con la misma sesión
```

La ruta YUV se cierra por separado y nunca valida RAW.

Registrar por separado: latencia de feedback táctil, espera en cola, 3A, adquisición, momento en
que Camera2 vuelve a aceptar otro still, pipeline, JPEG, MediaStore y total. Navegar a Gallery
mientras un payload ya adquirido se procesa: debe terminar y refrescar la cuadrícula. En
background, Camera2 debe cerrarse y una solicitud aún no adquirida debe fallar de forma visible,
no desaparecer.

Antes de conectar hardware puede ejecutarse el smoke/golden JVM:

```powershell
.\gradlew.bat :pipeline:test
.\gradlew.bat :pipeline:rawPipelineBenchmark `
  '-Pfixture=raw12mp-rggb' '-Pwarmup=1' '-Piterations=5'
```

Conservar el JSON y registrar JDK/CPU. No trasladar sus milisegundos a Android ni afirmar
compatibilidad RAW física. En dispositivo, ejecutar el mismo escenario desde Diagnostics dev y
separar `queue_wait`, screen flash, 3A, sensor/callback/copia, pipeline, JPEG, MediaStore y catálogo.
