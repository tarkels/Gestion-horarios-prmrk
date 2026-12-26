package com.mycompany.apphorario;

import java.io.File;
import java.io.IOException;
import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import technology.tabula.ObjectExtractor;
import technology.tabula.Page;
import technology.tabula.PageIterator;
import technology.tabula.RectangularTextContainer;
import technology.tabula.Table;
import technology.tabula.extractors.BasicExtractionAlgorithm;
import technology.tabula.extractors.SpreadsheetExtractionAlgorithm;

/**
 * Extrae los turnos semanales de un trabajador a partir de cuadrantes en PDF
 * mediante PDFBox y Tabula.
 *
 * <p>Combina tres estrategias de lectura: detección directa por rejilla
 * ({@link SpreadsheetExtractionAlgorithm}), formato dividido {@code IN/OUT} y
 * formato unificado basado en centros geométricos de columnas.</p>
 */
public final class LectorPDF {

    private static final int DIAS_SEMANA = 7;
    private static final long UMBRAL_DESCANSO_MINUTOS = 360L;
    private static final int DESCANSO_ESTANDAR_MINUTOS = 30;
    private static final Locale LOCALE_ES = Locale.forLanguageTag("es-ES");

    private static final Pattern PATRON_HORA = Pattern.compile("(\\d{1,2})[:.](\\d{2})");
    private static final Pattern PATRON_FECHA = Pattern.compile("(\\d{1,2})[/.](\\d{1,2})[/.](\\d{2,4})");
    private static final Pattern PATRON_SOLO_DIGITOS = Pattern.compile("^[0-9]+$");
    private static final Pattern PATRON_VACACIONES_V = Pattern.compile("^(V\\s*)+$");
    private static final Pattern PATRON_VACACIONES_FVAP = Pattern.compile("^(FVAP\\s*)+$");

    private LectorPDF() {
    }

    /**
     * Procesa un archivo PDF de cuadrante semanal y devuelve los siete registros
     * diarios correspondientes al trabajador indicado.
     *
     * @param archivoPdf archivo PDF del cuadrante.
     * @param empleado trabajador cuyos apellidos se buscan en la tabla.
     * @return lista con los turnos diarios extraídos para la semana del cuadrante.
     * @throws IOException si el PDF no contiene tablas, no se detectan fechas o no aparece el trabajador.
     */
    public static List<RegistroTurno> procesarPDF(File archivoPdf, Trabajador empleado) throws IOException {
        try (PDDocument document = Loader.loadPDF(archivoPdf)) {
            ObjectExtractor extractor = new ObjectExtractor(document);
            BasicExtractionAlgorithm basic = new BasicExtractionAlgorithm();
            SpreadsheetExtractionAlgorithm spreadsheet = new SpreadsheetExtractionAlgorithm();

            PageIterator paginas = extractor.extract();
            List<Table> todasLasTablas = new ArrayList<>();
            List<Table> tablasConCuadricula = new ArrayList<>();
            while (paginas.hasNext()) {
                Page pagina = paginas.next();
                todasLasTablas.addAll(basic.extract(pagina));
                tablasConCuadricula.addAll(spreadsheet.extract(pagina));
            }

            if (todasLasTablas.isEmpty()) {
                throw new IOException("Tabula no pudo encontrar ninguna tabla en el PDF.");
            }

            List<LocalDate> fechasSemana = extraerFechasTabula(todasLasTablas);
            if (fechasSemana.isEmpty()) {
                throw new IOException("No se pudieron detectar las fechas de la semana en la cabecera.");
            }

            // Priorizamos la rejilla completa porque mantiene en una sola fila nombres multilínea.
            List<RectangularTextContainer> filaCuadricula = buscarFilaEmpleado(tablasConCuadricula, empleado);
            List<RectangularTextContainer> diasCuadricula = extraerSieteCeldasDeDia(filaCuadricula, empleado);
            if (diasCuadricula != null) {
                List<Float> centros = new ArrayList<>(DIAS_SEMANA);
                for (RectangularTextContainer celda : diasCuadricula) {
                    centros.add((float) (celda.getLeft() + celda.getRight()) / 2f);
                }
                return interpretarFormatoAUnificado(diasCuadricula, fechasSemana, centros, empleado.getId());
            }

            List<RectangularTextContainer> filaEmpleado = buscarFilaEmpleado(todasLasTablas, empleado);
            if (filaEmpleado == null) {
                throw new IOException("No se encontró al empleado '" + empleado.getApellidos() + "' en la tabla.");
            }

            if (esFormatoDivididoInOut(todasLasTablas)) {
                return interpretarFormatoBDividido(filaEmpleado, fechasSemana, empleado.getId());
            }

            List<Float> centrosDias = extraerCentrosDeDias(todasLasTablas);
            return interpretarFormatoAUnificado(filaEmpleado, fechasSemana, centrosDias, empleado.getId());
        }
    }

    // -------------------------------------------------------------------------
    // Motores de interpretación
    // -------------------------------------------------------------------------

    private static List<RegistroTurno> interpretarFormatoBDividido(
            List<RectangularTextContainer> fila, List<LocalDate> fechas, int empleadoId) {
        List<RegistroTurno> turnos = new ArrayList<>(DIAS_SEMANA);
        List<String> celdasLimpias = new ArrayList<>();
        boolean empleadoEncontrado = false;

        for (RectangularTextContainer celda : fila) {
            String textoOriginal = celda.getText().trim();
            String textoNorm = normalizarTexto(textoOriginal);

            if (!PATRON_SOLO_DIGITOS.matcher(textoNorm).matches()
                    && !textoNorm.isEmpty()
                    && !esMarcadorVacaciones(textoOriginal)
                    && !PATRON_HORA.matcher(textoOriginal).find()) {
                empleadoEncontrado = true;
                continue;
            }
            if (empleadoEncontrado) {
                celdasLimpias.add(textoOriginal);
            }
        }

        int idx = 0;
        for (int i = 0; i < DIAS_SEMANA; i++) {
            RegistroTurno turno = crearTurnoBase(empleadoId, fechas.get(i));
            List<String> horasDia = new ArrayList<>();
            boolean esVacaciones = false;

            int celdasAProcesar = 2;
            while (celdasAProcesar > 0 && idx < celdasLimpias.size()) {
                String textoCelda = celdasLimpias.get(idx);
                if (esMarcadorVacaciones(textoCelda)) {
                    esVacaciones = true;
                } else {
                    Matcher m = PATRON_HORA.matcher(textoCelda);
                    while (m.find()) {
                        horasDia.add(normalizarHora(m.group(1) + ":" + m.group(2)));
                    }
                }
                idx++;
                celdasAProcesar--;
            }

            asignarHorasATurno(turno, horasDia, esVacaciones);
            turnos.add(turno);
        }
        return turnos;
    }

    private static List<RegistroTurno> interpretarFormatoAUnificado(
            List<RectangularTextContainer> fila, List<LocalDate> fechas,
            List<Float> centrosDias, int empleadoId) {
        List<RegistroTurno> turnos = new ArrayList<>(DIAS_SEMANA);
        List<List<String>> horasPorDia = new ArrayList<>(DIAS_SEMANA);
        boolean[] vacasPorDia = new boolean[DIAS_SEMANA];
        for (int i = 0; i < DIAS_SEMANA; i++) {
            horasPorDia.add(new ArrayList<>());
        }

        for (RectangularTextContainer celda : fila) {
            String textoOriginal = celda.getText().trim();
            String textoNorm = normalizarTexto(textoOriginal);

            if (PATRON_SOLO_DIGITOS.matcher(textoNorm).matches() || textoNorm.isEmpty()) {
                continue;
            }

            boolean esVacaciones = esMarcadorVacaciones(textoOriginal);
            List<String> horasExtraidas = new ArrayList<>();
            Matcher m = PATRON_HORA.matcher(textoOriginal);
            while (m.find()) {
                horasExtraidas.add(normalizarHora(m.group(1) + ":" + m.group(2)));
            }

            if (esVacaciones || !horasExtraidas.isEmpty()) {
                float xCelda = (float) (celda.getLeft() + celda.getRight()) / 2f;
                int diaAsignado = 0;
                float minDist = Float.MAX_VALUE;
                for (int i = 0; i < centrosDias.size(); i++) {
                    float dist = Math.abs(xCelda - centrosDias.get(i));
                    if (dist < minDist) {
                        minDist = dist;
                        diaAsignado = i;
                    }
                }
                if (esVacaciones) {
                    vacasPorDia[diaAsignado] = true;
                }
                horasPorDia.get(diaAsignado).addAll(horasExtraidas);
            }
        }

        for (int i = 0; i < DIAS_SEMANA; i++) {
            RegistroTurno turno = crearTurnoBase(empleadoId, fechas.get(i));
            asignarHorasATurno(turno, horasPorDia.get(i), vacasPorDia[i]);
            turnos.add(turno);
        }
        return turnos;
    }

    // -------------------------------------------------------------------------
    // Detección de estructura, fechas y empleado
    // -------------------------------------------------------------------------

    private static List<RectangularTextContainer> extraerSieteCeldasDeDia(
            List<RectangularTextContainer> fila, Trabajador empleado) {
        if (fila == null) {
            return null;
        }
        String clave = normalizarTexto(empleado.getApellidos()).replace(" ", "");
        if (clave.isEmpty()) {
            return null;
        }
        int columnaNombre = -1;
        for (int i = 0; i < fila.size(); i++) {
            String texto = normalizarTexto(fila.get(i).getText()).replace(" ", "");
            if (texto.contains(clave)) {
                columnaNombre = i;
                break;
            }
        }
        if (columnaNombre < 0 || fila.size() - columnaNombre - 1 != DIAS_SEMANA) {
            return null;
        }

        List<RectangularTextContainer> dias =
                new ArrayList<>(fila.subList(columnaNombre + 1, fila.size()));
        double derechaAnterior = fila.get(columnaNombre).getRight();
        double top = dias.get(0).getTop();
        double bottom = dias.get(0).getBottom();
        for (RectangularTextContainer celda : dias) {
            if (celda.getWidth() <= 0 || celda.getHeight() <= 0
                    || Math.abs(celda.getLeft() - derechaAnterior) > 1.0
                    || Math.abs(celda.getTop() - top) > 1.0
                    || Math.abs(celda.getBottom() - bottom) > 1.0) {
                return null;
            }
            derechaAnterior = celda.getRight();
        }
        return dias;
    }

    private static boolean esFormatoDivididoInOut(List<Table> tablas) {
        for (Table tabla : tablas) {
            for (List<RectangularTextContainer> fila : tabla.getRows()) {
                for (RectangularTextContainer celda : fila) {
                    String texto = celda.getText().toUpperCase(Locale.ROOT).trim();
                    if (texto.contains("(IN)") || texto.contains("(OUT)")) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static List<LocalDate> extraerFechasTabula(List<Table> tablas) {
        List<LocalDate> fechasEncontradas = new ArrayList<>();

        for (Table tabla : tablas) {
            for (List<RectangularTextContainer> fila : tabla.getRows()) {
                for (RectangularTextContainer celda : fila) {
                    Matcher m = PATRON_FECHA.matcher(celda.getText());
                    while (m.find()) {
                        try {
                            int d = Integer.parseInt(m.group(1));
                            int mes = Integer.parseInt(m.group(2));
                            int a = Integer.parseInt(m.group(3));
                            if (a < 100) {
                                a += 2000;
                            }
                            fechasEncontradas.add(LocalDate.of(a, mes, d));
                        } catch (Exception ignored) {
                            // Ignoramos coincidencias que no correspondan a fechas reales.
                        }
                    }
                }
            }
        }

        List<LocalDate> fechas = new ArrayList<>(DIAS_SEMANA);
        if (!fechasEncontradas.isEmpty()) {
            Map<LocalDate, Integer> votos = new HashMap<>();
            for (LocalDate f : fechasEncontradas) {
                LocalDate lunes = f.with(DayOfWeek.MONDAY);
                votos.put(lunes, votos.getOrDefault(lunes, 0) + 1);
            }
            LocalDate lunesGanador = null;
            int max = -1;
            for (Map.Entry<LocalDate, Integer> entry : votos.entrySet()) {
                if (entry.getValue() > max) {
                    max = entry.getValue();
                    lunesGanador = entry.getKey();
                }
            }
            if (lunesGanador != null) {
                for (int i = 0; i < DIAS_SEMANA; i++) {
                    fechas.add(lunesGanador.plusDays(i));
                }
            }
        }
        return fechas;
    }

    private static List<Float> extraerCentrosDeDias(List<Table> tablas) {
        List<Float> dateCenters = new ArrayList<>();
        for (Table tabla : tablas) {
            for (List<RectangularTextContainer> row : tabla.getRows()) {
                for (RectangularTextContainer cell : row) {
                    String t = cell.getText().trim();
                    if (t.matches(".*\\d{1,2}[/.]\\d{1,2}[/.]\\d+.*")) {
                        dateCenters.add((float) (cell.getLeft() + cell.getRight()) / 2f);
                    }
                }
            }
        }

        List<Float> finalCenters = new ArrayList<>();
        Collections.sort(dateCenters);
        for (float x : dateCenters) {
            boolean found = false;
            for (int i = 0; i < finalCenters.size(); i++) {
                if (Math.abs(finalCenters.get(i) - x) < 30.0f) {
                    finalCenters.set(i, (finalCenters.get(i) + x) / 2f);
                    found = true;
                    break;
                }
            }
            if (!found) {
                finalCenters.add(x);
            }
        }

        if (finalCenters.size() != DIAS_SEMANA) {
            float minTimeX = Float.MAX_VALUE;
            float maxTableX = 0f;
            for (Table tabla : tablas) {
                if (tabla.getRight() > maxTableX) {
                    maxTableX = (float) tabla.getRight();
                }
                for (List<RectangularTextContainer> row : tabla.getRows()) {
                    for (RectangularTextContainer cell : row) {
                        String t = cell.getText().trim();
                        if (t.matches(".*\\d{1,2}:\\d{2}.*") || esMarcadorVacaciones(t)) {
                            if (cell.getLeft() < minTimeX) {
                                minTimeX = (float) cell.getLeft();
                            }
                        }
                    }
                }
            }
            finalCenters.clear();
            if (minTimeX < maxTableX) {
                float step = (maxTableX - minTimeX) / DIAS_SEMANA;
                for (int i = 0; i < DIAS_SEMANA; i++) {
                    finalCenters.add(minTimeX + (step * i) + (step / 2f));
                }
            }
        }
        Collections.sort(finalCenters);
        return finalCenters;
    }

    private static List<RectangularTextContainer> buscarFilaEmpleado(List<Table> tablas, Trabajador emp) {
        String claveSolida = normalizarTexto(emp.getApellidos()).replace(" ", "");

        for (Table tabla : tablas) {
            for (List<RectangularTextContainer> fila : tabla.getRows()) {
                StringBuilder textoFila = new StringBuilder();
                for (RectangularTextContainer celda : fila) {
                    textoFila.append(celda.getText()).append(' ');
                }
                String lineaCruda = textoFila.toString().replaceAll("[\\r\\n]+", "");
                String lineaCompacta = normalizarTexto(lineaCruda).replace(" ", "");
                if (lineaCompacta.contains(claveSolida)) {
                    return fila;
                }
            }
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Auxiliares de turnos y texto
    // -------------------------------------------------------------------------

    private static RegistroTurno crearTurnoBase(int empleadoId, LocalDate fecha) {
        String diaSemana = fecha.getDayOfWeek().getDisplayName(TextStyle.FULL, LOCALE_ES);
        diaSemana = diaSemana.substring(0, 1).toUpperCase(LOCALE_ES) + diaSemana.substring(1);

        RegistroTurno turno = new RegistroTurno();
        turno.setEmpleadoId(empleadoId);
        turno.setFecha(fecha);
        turno.setDiaSemana(diaSemana);
        turno.setHorasComplementarias(0.0);
        return turno;
    }

    private static void asignarHorasATurno(RegistroTurno turno, List<String> horas, boolean esVacaciones) {
        if (esVacaciones) {
            turno.setTipoDia("VACACIONES");
            turno.setHoraEntrada(null);
            turno.setHoraSalida(null);
            turno.setMinutosDescanso(0);
        } else if (horas.size() >= 2) {
            turno.setTipoDia("NORMAL");
            Collections.sort(horas);
            LocalTime tEntrada = LocalTime.parse(horas.get(0));
            LocalTime tSalida = LocalTime.parse(horas.get(horas.size() - 1));

            turno.setHoraEntrada(tEntrada);
            turno.setHoraSalida(tSalida);

            long min = Duration.between(tEntrada, tSalida).toMinutes();
            turno.setMinutosDescanso(min > UMBRAL_DESCANSO_MINUTOS ? DESCANSO_ESTANDAR_MINUTOS : 0);
        } else {
            turno.setTipoDia("LIBRE");
            turno.setHoraEntrada(null);
            turno.setHoraSalida(null);
            turno.setMinutosDescanso(0);
        }
    }

    private static boolean esMarcadorVacaciones(String texto) {
        String t = normalizarTexto(texto);
        return PATRON_VACACIONES_V.matcher(t).matches()
                || PATRON_VACACIONES_FVAP.matcher(t).matches();
    }

    private static String normalizarTexto(String texto) {
        if (texto == null) {
            return "";
        }
        String sinTildes = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String mayus = sinTildes.toUpperCase(Locale.ROOT);
        String sinAmbiguos = mayus.replace("L", "I").replace("Ñ", "N");
        return sinAmbiguos.replaceAll("[^A-Z0-9 ]", " ").replaceAll("\\s+", " ").trim();
    }

    private static String normalizarHora(String hora) {
        String[] partes = hora.split(":");
        int h = Integer.parseInt(partes[0]);
        int m = Integer.parseInt(partes[1]);
        return String.format("%02d:%02d", h, m);
    }
}