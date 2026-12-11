# Alarma de movimiento y luz con ESP32

Proyecto final de **Sistemas Empotrados** en ITSON.

**Equipo:** Angel Beltran y José Antonio

El ESP32 lee un sensor PIR HC-SR501 y un módulo LDR. Según el movimiento, la lectura de luz y el modo elegido, activa un LED y un buzzer pasivo. También muestra el estado en una página web local y manda las lecturas a una PC para guardarlas en MySQL y consultarlas en una aplicación Java.

## Componentes y conexiones

| Componente | Conexión al ESP32 |
| --- | --- |
| Salida del PIR HC-SR501 | GPIO 27 |
| D0 del módulo LDR | GPIO 34 |
| LED externo, con resistencia en serie | GPIO 18 |
| Buzzer pasivo | GPIO 19 |

El PIR se alimenta con 5 V. Alimenta el módulo LDR con 3.3 V y conecta todos los GND en común. Las entradas del ESP32 no toleran 5 V. No cambies cables mientras el circuito está encendido.

## Qué necesitas en la computadora

- Windows 10 u 11
- MySQL Server 8
- Python 3.10 o posterior
- JDK 17 o posterior
- Apache Maven
- Arduino IDE 2 si necesitas cargar o modificar el firmware
- Cable USB de datos para el ESP32

## Obtener el proyecto

Clona este repositorio y entra a su carpeta principal:

~~~powershell
git clone https://github.com/angelgbd/proyecto_alarma_pir_ldr.git
cd proyecto_alarma_pir_ldr
~~~

## Preparación inicial

Haz esta preparación una sola vez por computadora.

### 1. Preparar MySQL

Inicia el servicio de MySQL. En MySQL Workbench, abre database/crear_bd.sql y ejecútalo una vez. Crea la base alarma_pir_ldr y la tabla lecturas.

### 2. Crear la configuración local

En PowerShell, desde la carpeta principal del proyecto, copia los archivos de ejemplo solo si todavía no existen:

~~~powershell
Copy-Item pc-python\config.ini.example pc-python\config.ini
Copy-Item pc-java\db.properties.example pc-java\db.properties
~~~

Edita pc-python/config.ini y pc-java/db.properties con el puerto COM y la contraseña local de MySQL. No compartas estos archivos ni los subas a GitHub: están excluidos por .gitignore.

El número de puerto suele ser COM5, pero puede cambiar. Puedes verlo en Administrador de dispositivos > Puertos (COM y LPT).

### 3. Instalar las dependencias de Python

Desde la carpeta principal del proyecto, ejecuta:

~~~powershell
py -m venv pc-python\.venv
pc-python\.venv\Scripts\python.exe -m pip install -r pc-python\requirements.txt
~~~

### 4. Cargar el firmware al ESP32

Si el sketch todavía no está cargado:

1. En Arduino IDE instala el paquete de placas ESP32 de Espressif y la biblioteca NoDelay 2.2.0.
2. Instala el complemento arduino-littlefs-upload y reinicia Arduino IDE.
3. Abre firmware/Alarma_PIR_LDR/Alarma_PIR_LDR.ino.
4. Selecciona la placa ESP32 Dev Module y el puerto COM del ESP32.
5. Desde Ctrl+Shift+P, ejecuta Upload LittleFS to Pico/ESP8266/ESP32 para cargar los archivos de la carpeta data.
6. Pulsa Subir en Arduino IDE para cargar el sketch.

El Monitor Serial debe estar cerrado cuando Python use el puerto COM.

## Cómo iniciar el sistema

Repite estos pasos cada vez que quieras usar el proyecto. Ejecuta los comandos desde la carpeta principal del proyecto, salvo cuando el paso indique cambiar a una subcarpeta.

1. Conecta el ESP32 por USB y espera **60 segundos** a que termine el calentamiento del PIR.
2. Asegúrate de que el servicio MySQL esté iniciado.
3. Cierra el Monitor Serial de Arduino IDE.
4. Abre PowerShell, entra a pc-python e inicia el recolector:

   ~~~powershell
   cd pc-python
   .\.venv\Scripts\python.exe recolector.py
   ~~~

   Deja esa ventana abierta. Debe indicar que se conectó al ESP32 y empezar a guardar lecturas.

5. Abre una segunda ventana de PowerShell, entra a pc-java e inicia la aplicación:

   ~~~powershell
   cd pc-java
   mvn -q exec:java
   ~~~

6. En Java, selecciona las fechas que quieras consultar y pulsa **Consultar**.
7. Para ver la página desde el teléfono, conéctalo a la red Wi-Fi Alarma-PIR-LDR, usa la clave alarma1234 y abre http://192.168.4.1. La red local no proporciona Internet.

Para detener el recolector, vuelve a su ventana y pulsa Ctrl+C. Después puedes cerrar Java y desconectar el ESP32.

## Consultar las lecturas en MySQL

En MySQL Workbench ejecuta:

~~~sql
USE alarma_pir_ldr;

SELECT *
FROM lecturas
ORDER BY fecha_hora DESC
LIMIT 20;
~~~

## Estados del sistema

El ESP32 actualiza sus sensores cada 500 ms. Durante los primeros 60 segundos queda en CALIBRANDO y mantiene apagados los actuadores.

~~~mermaid
stateDiagram-v2
  [*] --> CALIBRANDO
  CALIBRANDO --> VIGILANCIA: termina el calentamiento sin movimiento
  CALIBRANDO --> ALARMA: termina el calentamiento y se cumple el modo
  CALIBRANDO --> MOVIMIENTO_CON_LUZ: movimiento, modo nocturno y hay luz
  VIGILANCIA --> ALARMA: movimiento y (modo siempre o está oscuro)
  VIGILANCIA --> MOVIMIENTO_CON_LUZ: movimiento, modo nocturno y hay luz
  MOVIMIENTO_CON_LUZ --> ALARMA: continúa el movimiento y cambia a oscuridad
  MOVIMIENTO_CON_LUZ --> VIGILANCIA: termina el movimiento
  ALARMA --> VIGILANCIA: termina el movimiento
  ALARMA --> MOVIMIENTO_CON_LUZ: continúa el movimiento y hay luz en modo nocturno
~~~

## Solución de problemas

- **Python no puede abrir COM5:** cambia el puerto en pc-python/config.ini si Windows muestra otro. Cierra Arduino Serial Monitor y cualquier programa que esté usando ese puerto.
- **No se guardan lecturas:** confirma que Python siga corriendo y que MySQL80 esté iniciado.
- **Java no muestra los registros nuevos:** revisa el rango de fechas y pulsa Consultar.
- **El Wi-Fi del ESP32 indica que no tiene Internet:** es normal; mantén el teléfono conectado y abre http://192.168.4.1.
- **El sistema no activa la alarma en el modo nocturno:** revisa el potenciómetro del LDR y confirma si D0 cambia al iluminar y al tapar el sensor.
