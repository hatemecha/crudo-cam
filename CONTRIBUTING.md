# Contribuir a CrudoCam

CrudoCam es un proyecto personal y experimental. Se aceptan correcciones acotadas que mantengan
clara la diferencia entre RAW público y YUV procesado por el ISP. Abrir un issue antes de un cambio
grande evita trabajo que luego no encaje con el alcance.

## Preparar el entorno

Necesita JDK 17 y Android SDK Platform 37. Clone el repositorio y ejecute:

```powershell
.\gradlew.bat test
.\gradlew.bat :app:assembleDevDebug
```

En macOS o Linux, use `./gradlew`.

No incluya `local.properties`, claves de firma, APK, capturas, diagnósticos de dispositivos ni
otros archivos locales. El `.gitignore` cubre los nombres habituales, pero revise el diff antes de
publicarlo.

## Enviar un cambio

1. Explique el problema y el comportamiento esperado.
2. Mantenga el cambio pequeño y separado de refactors no relacionados.
3. Añada o actualice pruebas cuando cambie lógica determinista.
4. Ejecute tests y lint.
5. Documente lo que solo pudo comprobarse por inspección.

El workflow `Android quality` ejecuta tests (incluido golden/benchmark smoke sin umbral temporal),
lint prod, builds dev/prod debug, prod release y device-probe con JDK 17. No publica APK ni
necesita secretos.

Para cambios del pipeline compare el oráculo y la implementación optimizada:

```powershell
.\gradlew.bat :pipeline:rawPipelineBenchmark `
  '-Pfixture=exact-rggb' '-Pwarmup=5' '-Piterations=25'
```

El SHA y la diferencia por canal sí son gates de corrección; los milisegundos locales no son un
gate de CI compartido.

Para cambios de cámara o pipeline, indique el formato de entrada, procedencia, tamaño, row/pixel
stride, orientación y forma de validar el resultado. Una prueba con fixture no reemplaza una
captura física. Si usa hardware, siga
[docs/DEVICE_VALIDATION.md](docs/DEVICE_VALIDATION.md) y elimine datos personales antes de
adjuntar un reporte.

## Criterios de revisión

Un cambio debe:

- conservar la procedencia `RAW` o `ISP` sin ambigüedad;
- liberar `Image`, superficies, sesiones y streams en rutas de éxito, error y cancelación;
- mantener acotado el uso de memoria;
- no añadir red, telemetría ni servicios privados sin una justificación y documentación explícitas;
- respetar Android 10 o posterior, insets, rotación y accesibilidad;
- mantener documentación y comportamiento de acuerdo.

El mantenedor conserva la decisión final sobre alcance y releases. La recepción de un pull request
no implica un plazo de revisión ni soporte futuro.
