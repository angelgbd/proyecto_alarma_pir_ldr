package mx.itson.alarma;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * GUI local para resumir y graficar las lecturas que guardo el recolector Python.
 * Los intervalos ingresados por el usuario se interpretan en la hora local de la PC.
 */
public final class EstadisticasApp extends JFrame {
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ISO_LOCAL_DATE;

    private final JTextField campoDesde =
            new JTextField(LocalDate.now().minusDays(1).format(FECHA), 10);
    private final JTextField campoHasta =
            new JTextField(LocalDate.now().format(FECHA), 10);
    private final JButton botonConsultar = new JButton("Consultar");
    private final JLabel etiquetaResumen = new JLabel("Elige un periodo y consulta la base de datos.");
    private final JLabel etiquetaEstado = new JLabel(" ");
    private final GraficaPanel grafica = new GraficaPanel();

    public static void main(String[] args) {
        java.awt.EventQueue.invokeLater(() -> new EstadisticasApp().setVisible(true));
    }

    private EstadisticasApp() {
        super("Alarma PIR y luz - Estadísticas");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(900, 600));
        setSize(1100, 720);
        setLocationRelativeTo(null);

        JPanel contenido = new JPanel(new BorderLayout(16, 16));
        contenido.setBorder(BorderFactory.createEmptyBorder(22, 24, 18, 24));
        contenido.setBackground(new Color(242, 246, 250));

        JLabel titulo = new JLabel("Historial de sensores");
        titulo.setFont(titulo.getFont().deriveFont(Font.BOLD, 25f));

        JPanel selectorFechas = new JPanel();
        selectorFechas.setOpaque(false);
        selectorFechas.add(new JLabel("Desde (AAAA-MM-DD):"));
        selectorFechas.add(campoDesde);
        selectorFechas.add(new JLabel("Hasta (AAAA-MM-DD):"));
        selectorFechas.add(campoHasta);
        selectorFechas.add(botonConsultar);

        JPanel encabezado = new JPanel(new BorderLayout(10, 10));
        encabezado.setOpaque(false);
        encabezado.add(titulo, BorderLayout.NORTH);
        encabezado.add(selectorFechas, BorderLayout.CENTER);

        JPanel pie = new JPanel(new BorderLayout(8, 8));
        pie.setOpaque(false);
        etiquetaResumen.setFont(etiquetaResumen.getFont().deriveFont(Font.BOLD, 14f));
        pie.add(etiquetaResumen, BorderLayout.NORTH);
        pie.add(etiquetaEstado, BorderLayout.SOUTH);

        grafica.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(218, 226, 236)),
                BorderFactory.createEmptyBorder(10, 10, 10, 10)));

        contenido.add(encabezado, BorderLayout.NORTH);
        contenido.add(grafica, BorderLayout.CENTER);
        contenido.add(pie, BorderLayout.SOUTH);
        setContentPane(contenido);

        botonConsultar.addActionListener(this::consultarPeriodo);
        campoHasta.addActionListener(this::consultarPeriodo);
        campoDesde.addActionListener(this::consultarPeriodo);
        consultarPeriodo(null);
    }

    private void consultarPeriodo(ActionEvent evento) {
        final LocalDate desde;
        final LocalDate hasta;
        try {
            desde = LocalDate.parse(campoDesde.getText().trim(), FECHA);
            hasta = LocalDate.parse(campoHasta.getText().trim(), FECHA);
            if (hasta.isBefore(desde)) {
                throw new IllegalArgumentException("La fecha final debe ser igual o posterior a la inicial.");
            }
        } catch (RuntimeException error) {
            etiquetaEstado.setText("Revisa las fechas: usa AAAA-MM-DD y un periodo válido.");
            return;
        }

        botonConsultar.setEnabled(false);
        etiquetaEstado.setText("Consultando MySQL...");

        new SwingWorker<Resultados, Void>() {
            @Override
            protected Resultados doInBackground() throws Exception {
                return consultarBaseDeDatos(desde, hasta);
            }

            @Override
            protected void done() {
                botonConsultar.setEnabled(true);
                try {
                    Resultados resultados = get();
                    grafica.setPuntos(resultados.puntos);
                    etiquetaResumen.setText(
                            "Lecturas: " + resultados.totalLecturas
                                    + "    Movimiento: " + resultados.totalMovimiento
                                    + "    Oscuridad: " + resultados.totalOscuridad);
                    etiquetaEstado.setText(
                            resultados.totalLecturas == 0
                                    ? "No hay lecturas guardadas en ese periodo."
                                    : "Datos locales de " + desde + " a " + hasta + ".");
                } catch (Exception error) {
                    Throwable causa = error.getCause() == null ? error : error.getCause();
                    etiquetaEstado.setText("No se pudo consultar: " + causa.getMessage());
                    grafica.setPuntos(List.of());
                }
            }
        }.execute();
    }

    private static Resultados consultarBaseDeDatos(LocalDate desde, LocalDate hasta)
            throws IOException, SQLException {
        Properties propiedades = new Properties();
        Path archivo = Path.of("db.properties");
        if (!Files.exists(archivo)) {
            throw new IOException(
                    "Falta db.properties. Copia db.properties.example y completa tus datos de MySQL.");
        }
        try (InputStream entrada = Files.newInputStream(archivo)) {
            propiedades.load(new java.io.InputStreamReader(entrada, StandardCharsets.UTF_8));
        }

        String url = propiedades.getProperty("url", "").trim();
        String usuario = propiedades.getProperty("user", "").trim();
        String contrasena = propiedades.getProperty("password", "");
        if (url.isEmpty()) {
            throw new IOException("La propiedad url está vacía en db.properties.");
        }

        String sql = """
                SELECT DATE_FORMAT(fecha_hora, '%Y-%m-%d %H:00') AS hora,
                       COUNT(*) AS lecturas,
                       COALESCE(SUM(movimiento), 0) AS movimientos,
                       COALESCE(SUM(oscuridad), 0) AS oscuridad
                FROM lecturas
                WHERE fecha_hora >= ? AND fecha_hora < ?
                GROUP BY hora
                ORDER BY hora
                """;

        Resultados resultados = new Resultados();
        try (Connection conexion = DriverManager.getConnection(url, usuario, contrasena);
             PreparedStatement consulta = conexion.prepareStatement(sql)) {
            consulta.setObject(1, desde.atStartOfDay());
            consulta.setObject(2, hasta.plusDays(1).atStartOfDay());

            try (ResultSet filas = consulta.executeQuery()) {
                while (filas.next()) {
                    long lecturas = filas.getLong("lecturas");
                    long movimientos = filas.getLong("movimientos");
                    long oscuridad = filas.getLong("oscuridad");
                    resultados.puntos.add(new PuntoHora(
                            filas.getString("hora"), movimientos, oscuridad));
                    resultados.totalLecturas += lecturas;
                    resultados.totalMovimiento += movimientos;
                    resultados.totalOscuridad += oscuridad;
                }
            }
        }
        return resultados;
    }

    private static final class Resultados {
        private final List<PuntoHora> puntos = new ArrayList<>();
        private long totalLecturas;
        private long totalMovimiento;
        private long totalOscuridad;
    }

    private static final class PuntoHora {
        private final String hora;
        private final long movimientos;
        private final long oscuridad;

        private PuntoHora(String hora, long movimientos, long oscuridad) {
            this.hora = hora;
            this.movimientos = movimientos;
            this.oscuridad = oscuridad;
        }
    }

    private static final class GraficaPanel extends JPanel {
        private static final Color COLOR_MOVIMIENTO = new Color(33, 107, 168);
        private static final Color COLOR_OSCURIDAD = new Color(232, 160, 54);
        private List<PuntoHora> puntos = List.of();

        private GraficaPanel() {
            setBackground(Color.WHITE);
            setPreferredSize(new Dimension(820, 430));
        }

        private void setPuntos(List<PuntoHora> nuevosPuntos) {
            puntos = List.copyOf(nuevosPuntos);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int ancho = getWidth();
            int alto = getHeight();
            int izquierda = 76;
            int derecha = 26;
            int arriba = 58;
            int abajo = 66;
            int anchoGrafica = Math.max(1, ancho - izquierda - derecha);
            int altoGrafica = Math.max(1, alto - arriba - abajo);

            dibujarLeyenda(g, izquierda, 25);

            if (puntos.isEmpty()) {
                g.setColor(new Color(88, 101, 120));
                g.setFont(g.getFont().deriveFont(15f));
                String mensaje = "No hay lecturas para mostrar";
                int textoX = (ancho - g.getFontMetrics().stringWidth(mensaje)) / 2;
                g.drawString(mensaje, textoX, arriba + altoGrafica / 2);
                g.dispose();
                return;
            }

            long maximo = 1;
            for (PuntoHora punto : puntos) {
                maximo = Math.max(maximo, Math.max(punto.movimientos, punto.oscuridad));
            }
            long escala = ((maximo + 3) / 4) * 4;

            g.setFont(g.getFont().deriveFont(11f));
            for (int marca = 0; marca <= 4; marca++) {
                int y = arriba + altoGrafica - (altoGrafica * marca / 4);
                long valor = escala * marca / 4;
                g.setColor(new Color(226, 232, 240));
                g.setStroke(new BasicStroke(1f));
                g.drawLine(izquierda, y, izquierda + anchoGrafica, y);
                g.setColor(new Color(92, 105, 123));
                g.drawString(Long.toString(valor), 20, y + 4);
            }

            double anchoBloque = (double) anchoGrafica / puntos.size();
            int anchoBarra = Math.max(2, Math.min(18, (int) (anchoBloque * 0.28)));
            for (int i = 0; i < puntos.size(); i++) {
                PuntoHora punto = puntos.get(i);
                int centro = izquierda + (int) ((i + 0.5) * anchoBloque);
                int altoMovimiento = (int) (punto.movimientos * altoGrafica / (double) escala);
                int altoOscuridad = (int) (punto.oscuridad * altoGrafica / (double) escala);

                g.setColor(COLOR_MOVIMIENTO);
                g.fillRoundRect(centro - anchoBarra - 2,
                        arriba + altoGrafica - altoMovimiento,
                        anchoBarra, Math.max(0, altoMovimiento), 4, 4);
                g.setColor(COLOR_OSCURIDAD);
                g.fillRoundRect(centro + 2,
                        arriba + altoGrafica - altoOscuridad,
                        anchoBarra, Math.max(0, altoOscuridad), 4, 4);

                if (i == 0 || i == puntos.size() - 1 || i == puntos.size() / 2) {
                    String texto = puntos.size() > 24
                            ? punto.hora.substring(5, 13)
                            : punto.hora.substring(11, 16);
                    int textoX = centro - g.getFontMetrics().stringWidth(texto) / 2;
                    g.setColor(new Color(92, 105, 123));
                    g.drawString(texto, textoX, arriba + altoGrafica + 23);
                }
            }

            g.setColor(new Color(52, 63, 79));
            g.drawString("Muestras con movimiento / oscuridad por hora", izquierda, alto - 18);
            g.dispose();
        }

        private static void dibujarLeyenda(Graphics2D g, int x, int y) {
            g.setFont(g.getFont().deriveFont(12f));
            g.setColor(COLOR_MOVIMIENTO);
            g.fillRoundRect(x, y - 10, 14, 14, 3, 3);
            g.setColor(new Color(52, 63, 79));
            g.drawString("Movimiento", x + 21, y + 1);
            g.setColor(COLOR_OSCURIDAD);
            g.fillRoundRect(x + 135, y - 10, 14, 14, 3, 3);
            g.setColor(new Color(52, 63, 79));
            g.drawString("Oscuridad", x + 156, y + 1);
        }
    }
}
