/*
  Alarma PIR + luz para ESP32 DevKit.

  Entradas:
    GPIO 27: salida digital del HC-SR501 (PIR)
    GPIO 34: salida digital D0 del modulo LDR

  Salidas:
    GPIO 18: LED externo con resistencia en serie
    GPIO 19: buzzer pasivo

  El ESP32 conserva solamente la lectura mas reciente en RAM. Cada lectura se
  envia por Serial como una linea JSON para que el recolector Python la guarde
  en MySQL. El recolector sincroniza la hora del ESP32 con el reloj de la PC.
*/

#include <Arduino.h>
#include <WiFi.h>
#include <WebServer.h>
#include <LittleFS.h>
#include <Preferences.h>
#include <NoDelay.h>
#include <sys/time.h>
#include <time.h>
#include <stdlib.h>
#include <string.h>

// Pines del montaje actual.
constexpr uint8_t PIN_PIR = 27;
constexpr uint8_t PIN_LDR_D0 = 34;
constexpr uint8_t PIN_LED = 18;
constexpr uint8_t PIN_BUZZER = 19;

// El modulo LDR entrega solo 0 o 1. Confirma esta polaridad al probarlo:
// true significa que D0=HIGH representa oscuridad; false significa D0=LOW.
constexpr bool LDR_OSCURIDAD_ES_HIGH = true;

constexpr unsigned long INTERVALO_LECTURA_MS = 500;
constexpr unsigned long CALENTAMIENTO_PIR_MS = 60000;
constexpr uint16_t FRECUENCIA_BUZZER_HZ = 2000;
constexpr uint8_t RESOLUCION_BUZZER_BITS = 8;

const char *AP_NOMBRE = "Alarma-PIR-LDR";
const char *AP_CLAVE = "alarma1234";

WebServer servidorWeb(80);
Preferences preferencias;

// La unica lectura de sensores que se conserva en el ESP32.
struct LecturaActual {
  bool movimiento = false;
  uint8_t ldrDigital = LOW;
  bool oscuridad = false;
};

enum EstadoSistema {
  CALIBRANDO_PIR,
  VIGILANCIA,
  MOVIMIENTO_CON_LUZ,
  ALARMA
};

LecturaActual ultimaLectura;
EstadoSistema estadoActual = CALIBRANDO_PIR;
bool lecturaDisponible = false;
bool calentamientoTerminado = false;
bool horaSincronizada = false;
bool modoNocturno = true;
bool buzzerListo = false;
bool littleFsListo = false;

noDelay temporizadorLectura(INTERVALO_LECTURA_MS);
noDelay temporizadorCalentamiento(CALENTAMIENTO_PIR_MS, false);

char bufferSerial[48];
size_t posicionBufferSerial = 0;

const char *textoEstado(EstadoSistema estado) {
  switch (estado) {
    case CALIBRANDO_PIR: return "CALIBRANDO";
    case VIGILANCIA: return "VIGILANCIA";
    case MOVIMIENTO_CON_LUZ: return "MOVIMIENTO_CON_LUZ";
    case ALARMA: return "ALARMA";
    default: return "DESCONOCIDO";
  }
}

void actualizarEstadoYActuadores() {
  if (!lecturaDisponible || !calentamientoTerminado) {
    estadoActual = CALIBRANDO_PIR;
  } else if (ultimaLectura.movimiento &&
             (!modoNocturno || ultimaLectura.oscuridad)) {
    estadoActual = ALARMA;
  } else if (ultimaLectura.movimiento && modoNocturno &&
             !ultimaLectura.oscuridad) {
    estadoActual = MOVIMIENTO_CON_LUZ;
  } else {
    estadoActual = VIGILANCIA;
  }

  const bool alarmaActiva = (estadoActual == ALARMA);
  digitalWrite(PIN_LED, alarmaActiva ? HIGH : LOW);
  if (buzzerListo) {
    ledcWriteTone(PIN_BUZZER, alarmaActiva ? FRECUENCIA_BUZZER_HZ : 0);
  }
}

void imprimirLecturaSerial() {
  Serial.print("{\"ts\":");
  if (!horaSincronizada) {
    Serial.print("null");
  } else {
    const time_t ahora = time(nullptr);
    struct tm utc;
    char marcaTiempo[25];
    gmtime_r(&ahora, &utc);
    strftime(marcaTiempo, sizeof(marcaTiempo), "%Y-%m-%dT%H:%M:%SZ", &utc);
    Serial.print('\"');
    Serial.print(marcaTiempo);
    Serial.print('\"');
  }

  Serial.print(",\"movimiento\":");
  Serial.print(ultimaLectura.movimiento ? 1 : 0);
  Serial.print(",\"ldr_digital\":");
  Serial.print(ultimaLectura.ldrDigital ? 1 : 0);
  Serial.print(",\"oscuridad\":");
  Serial.print(ultimaLectura.oscuridad ? 1 : 0);
  Serial.print(",\"estado\":\"");
  Serial.print(textoEstado(estadoActual));
  Serial.print("\",\"modo_nocturno\":");
  Serial.print(modoNocturno ? 1 : 0);
  Serial.println("}");
}

void tomarLectura() {
  ultimaLectura.movimiento = (digitalRead(PIN_PIR) == HIGH);
  ultimaLectura.ldrDigital = (digitalRead(PIN_LDR_D0) == HIGH) ? 1 : 0;
  const bool salidaAlta = (ultimaLectura.ldrDigital == HIGH);
  ultimaLectura.oscuridad =
      LDR_OSCURIDAD_ES_HIGH ? salidaAlta : !salidaAlta;
  lecturaDisponible = true;

  if (!calentamientoTerminado && temporizadorCalentamiento.update()) {
    calentamientoTerminado = true;
  }

  actualizarEstadoYActuadores();
  imprimirLecturaSerial();
}

void procesarComandoSerial(const char *linea) {
  if (strncmp(linea, "TIME,", 5) != 0) return;

  char *fin = nullptr;
  const long long segundosEpoch = strtoll(linea + 5, &fin, 10);
  if (fin == linea + 5 || *fin != '\0' || segundosEpoch < 1700000000LL) {
    Serial.println("#TIME_ERROR");
    return;
  }

  struct timeval horaPc;
  horaPc.tv_sec = static_cast<time_t>(segundosEpoch);
  horaPc.tv_usec = 0;
  if (settimeofday(&horaPc, nullptr) == 0) {
    horaSincronizada = true;
    Serial.println("#TIME_OK");
  } else {
    Serial.println("#TIME_ERROR");
  }
}

void atenderSerialSinBloqueo() {
  while (Serial.available() > 0) {
    const char c = static_cast<char>(Serial.read());
    if (c == '\r') continue;
    if (c == '\n') {
      bufferSerial[posicionBufferSerial] = '\0';
      procesarComandoSerial(bufferSerial);
      posicionBufferSerial = 0;
    } else if (posicionBufferSerial < sizeof(bufferSerial) - 1) {
      bufferSerial[posicionBufferSerial++] = c;
    } else {
      // Descarta una linea demasiado larga y espera el siguiente salto de linea.
      posicionBufferSerial = 0;
    }
  }
}

String leerArchivo(const char *ruta) {
  if (!littleFsListo) return String();
  File archivo = LittleFS.open(ruta, "r");
  if (!archivo) return String();
  String contenido = archivo.readString();
  archivo.close();
  return contenido;
}

String paginaPrincipal() {
  String html = leerArchivo("/index.html");
  if (html.length() == 0) return String();

  html.replace("{{PARAMETRO}}",
               modoNocturno ? "Solo si esta oscuro" : "Con cualquier nivel de luz");
  html.replace("{{ESTADO}}", textoEstado(estadoActual));
  html.replace("{{MOVIMIENTO}}",
               lecturaDisponible ? (ultimaLectura.movimiento ? "Detectado" : "No detectado")
                                 : "Esperando lectura");
  html.replace("{{LUZ}}",
               lecturaDisponible ? (ultimaLectura.oscuridad ? "Oscuridad" : "Luz")
                                 : "Esperando lectura");
  html.replace("{{MODO_NOCHE_SELECTED}}", modoNocturno ? "selected" : "");
  html.replace("{{MODO_SIEMPRE_SELECTED}}", modoNocturno ? "" : "selected");
  return html;
}

void atenderPaginaPrincipal() {
  const String html = paginaPrincipal();
  if (html.length() == 0) {
    servidorWeb.send(500, "text/plain; charset=utf-8",
                     "No se pudo leer /index.html desde LittleFS.");
    return;
  }
  servidorWeb.send(200, "text/html; charset=utf-8", html);
}

void atenderCss() {
  const String css = leerArchivo("/style.css");
  if (css.length() == 0) {
    servidorWeb.send(404, "text/plain; charset=utf-8",
                     "No se encontro /style.css en LittleFS.");
    return;
  }
  servidorWeb.send(200, "text/css; charset=utf-8", css);
}

void guardarConfiguracion() {
  if (servidorWeb.hasArg("modo")) {
    modoNocturno = (servidorWeb.arg("modo") == "noche");
    preferencias.putBool("modoNoche", modoNocturno);
    actualizarEstadoYActuadores();
  }
  servidorWeb.sendHeader("Location", "/");
  servidorWeb.send(303, "text/plain; charset=utf-8", "Configuracion guardada");
}

void iniciarServidorWeb() {
  WiFi.mode(WIFI_AP);
  const bool puntoAccesoListo = WiFi.softAP(AP_NOMBRE, AP_CLAVE);
  Serial.print("#WIFI_AP=");
  Serial.println(puntoAccesoListo ? WiFi.softAPIP().toString() : "ERROR");

  servidorWeb.on("/", HTTP_GET, atenderPaginaPrincipal);
  servidorWeb.on("/style.css", HTTP_GET, atenderCss);
  servidorWeb.on("/config", HTTP_POST, guardarConfiguracion);
  servidorWeb.onNotFound([]() {
    servidorWeb.send(404, "text/plain; charset=utf-8", "Ruta no encontrada");
  });
  servidorWeb.begin();
}

void setup() {
  Serial.begin(115200);

  pinMode(PIN_PIR, INPUT);
  pinMode(PIN_LDR_D0, INPUT);
  pinMode(PIN_LED, OUTPUT);
  digitalWrite(PIN_LED, LOW);

  buzzerListo =
      ledcAttach(PIN_BUZZER, FRECUENCIA_BUZZER_HZ, RESOLUCION_BUZZER_BITS);
  if (buzzerListo) {
    ledcWriteTone(PIN_BUZZER, 0);
  }

  preferencias.begin("alarma", false);
  modoNocturno = preferencias.getBool("modoNoche", true);

  littleFsListo = LittleFS.begin(true);
  if (!littleFsListo) {
    Serial.println("#ERROR_LITTLEFS");
  }

  temporizadorLectura.start();
  temporizadorCalentamiento.start();
  actualizarEstadoYActuadores();
  iniciarServidorWeb();
  Serial.println("#READY");
}

void loop() {
  servidorWeb.handleClient();
  atenderSerialSinBloqueo();

  if (temporizadorLectura.update()) {
    tomarLectura();
  }
}
