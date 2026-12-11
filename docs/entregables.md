# Entregables del proyecto final

Lista basada en el documento de requisitos del curso.

## Manual de usuario en PDF

- [ ] Modelo conceptual: sensores, actuadores, ESP32, navegador, Python, Java y MySQL, indicando en qué equipo corre cada componente.
- [ ] Ubicación de sensores, LED y buzzer en el modelo físico.
- [ ] Diagrama de estados de setup() y loop().
- [ ] Diagrama entidad-relación de la base local.
- [ ] Estructura y descripción de las tablas.
- [ ] Código del ESP32, incluido HTML, CSS y sensado.
- [ ] Código del recolector Python y de la aplicación Java.
- [ ] Liga accesible al video, narrado y con participación de los integrantes.
- [ ] Instrucciones para reconstruir el circuito, cargar el sketch y LittleFS, crear MySQL y arrancar Python y Java.

## Archivo RAR

- [ ] Sketch del ESP32 con archivos de data/.
- [ ] Recolector Python.
- [ ] Aplicación Java.
- [ ] Script database/crear_bd.sql.
- [ ] Manual PDF y demás documentos solicitados.
- [ ] Nombre final: proyFinalSE_<proyecto>_<ID1>_<ID2>.rar, con los IDs en orden ascendente.

## Diagramas preliminares

### Estados del programa

~~~mermaid
stateDiagram-v2
  [*] --> CALIBRANDO
  CALIBRANDO --> VIGILANCIA: termina 1 minuto y no hay movimiento
  CALIBRANDO --> ALARMA: termina 1 minuto y el movimiento cumple la configuración
  CALIBRANDO --> MOVIMIENTO_CON_LUZ: termina 1 minuto, modo nocturno y hay luz
  VIGILANCIA --> ALARMA: movimiento y (modo siempre o oscuridad)
  VIGILANCIA --> MOVIMIENTO_CON_LUZ: movimiento, modo nocturno y hay luz
  MOVIMIENTO_CON_LUZ --> ALARMA: sigue el movimiento y cambia a oscuridad
  MOVIMIENTO_CON_LUZ --> VIGILANCIA: deja de haber movimiento
  ALARMA --> VIGILANCIA: deja de haber movimiento
  ALARMA --> MOVIMIENTO_CON_LUZ: sigue el movimiento y cambia a luz con modo nocturno
~~~

### Entidad de la base de datos

~~~mermaid
erDiagram
  LECTURAS {
    BIGINT id PK
    DATETIME fecha_hora
    TINYINT movimiento
    TINYINT ldr_digital
    TINYINT oscuridad
    VARCHAR estado
    TINYINT modo_nocturno
  }
~~~
