package com.mycompany.apphorario;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Genera archivos en formato estándar iCalendar ({@code .ics}) a partir de una
 * lista de turnos de trabajo para su importación en aplicaciones de calendario.
 */
public final class ExportadorCalendar {

    private static final DateTimeFormatter ICS_FORMATTER =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final String TIPO_NORMAL = "NORMAL";

    private ExportadorCalendar() {
    }

    /**
     * Genera un archivo {@code .ics} con todos los turnos de tipo {@code NORMAL}
     * que dispongan de fecha y horario efectivo válidos.
     *
     * @param turnos lista de turnos a evaluar para la exportación.
     * @param empleado trabajador asociado a los turnos (opcional; si es {@code null} se usa {@code "Empleado"}).
     * @param archivoDestino archivo de salida donde se escribirá el calendario.
     * @throws IOException si ocurre un error al crear o escribir el archivo.
     */
    public static void generarArchivoICS(List<RegistroTurno> turnos, Trabajador empleado, File archivoDestino)
            throws IOException {
        ZoneId zonaLocal = ZoneId.systemDefault();
        ZoneId utc = ZoneId.of("UTC");
        String dtStamp = LocalDateTime.now().atZone(zonaLocal)
                .withZoneSameInstant(utc)
                .format(ICS_FORMATTER);
        String nombreEmpleado = (empleado != null) ? empleado.getNombre() : "Empleado";

        try (BufferedWriter writer = new BufferedWriter(new FileWriter(archivoDestino))) {
            writer.write("BEGIN:VCALENDAR\n");
            writer.write("VERSION:2.0\n");
            writer.write("PRODID:-//AppHorariosPrimark//GeneradorICS//ES\n");
            writer.write("CALSCALE:GREGORIAN\n");
            writer.write("METHOD:PUBLISH\n");

            for (RegistroTurno turno : turnos) {
                if (turno.getFecha() == null
                        || !TIPO_NORMAL.equals(turno.getTipoDia())
                        || turno.getEntradaEfectiva() == null
                        || turno.getSalidaEfectiva() == null) {
                    continue;
                }

                LocalDateTime inicio = LocalDateTime.of(turno.getFecha(), turno.getEntradaEfectiva());
                LocalDateTime fin = LocalDateTime.of(turno.getFecha(), turno.getSalidaEfectiva());
                if (fin.isBefore(inicio)) {
                    fin = fin.plusDays(1);
                }

                String dtStart = inicio.atZone(zonaLocal).withZoneSameInstant(utc).format(ICS_FORMATTER);
                String dtEnd = fin.atZone(zonaLocal).withZoneSameInstant(utc).format(ICS_FORMATTER);
                String uid = turno.getEmpleadoId() + "-" + turno.getFecha() + "@apphorarios.local";

                writer.write("BEGIN:VEVENT\n");
                writer.write("UID:" + uid + "\n");
                writer.write("DTSTAMP:" + dtStamp + "\n");
                writer.write("DTSTART:" + dtStart + "\n");
                writer.write("DTEND:" + dtEnd + "\n");
                writer.write("SUMMARY:Turno Primark - " + nombreEmpleado + "\n");

                if (turno.getObservaciones() != null && !turno.getObservaciones().isEmpty()) {
                    writer.write("DESCRIPTION:Observaciones: " + turno.getObservaciones() + "\n");
                } else {
                    writer.write("DESCRIPTION:Turno de trabajo planificado.\n");
                }

                writer.write("END:VEVENT\n");
            }

            writer.write("END:VCALENDAR\n");
        }
    }
}