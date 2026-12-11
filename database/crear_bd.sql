CREATE DATABASE IF NOT EXISTS alarma_pir_ldr
  CHARACTER SET utf8mb4
  COLLATE utf8mb4_unicode_ci;

USE alarma_pir_ldr;

CREATE TABLE IF NOT EXISTS lecturas (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  fecha_hora DATETIME NOT NULL,
  movimiento TINYINT UNSIGNED NOT NULL,
  ldr_digital TINYINT UNSIGNED NOT NULL,
  oscuridad TINYINT UNSIGNED NOT NULL,
  estado VARCHAR(32) NOT NULL,
  modo_nocturno TINYINT UNSIGNED NOT NULL,
  PRIMARY KEY (id),
  INDEX idx_lecturas_fecha_hora (fecha_hora),
  INDEX idx_lecturas_movimiento_fecha (movimiento, fecha_hora)
);
