package com.mycompany.apphorario;

import com.mycompany.apphorario.ServicioCopiasSeguridad.TipoCopia;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.zip.ZipFile;

/** Ejecutar con Run File en NetBeans. Solo utiliza datos ficticios. */
public class PruebaCrearCopia {
    public static void main(String[] args) throws Exception {
        Path ensayo = Files.createTempDirectory("ensayo-horarios-");
        Path base = ensayo.resolve("ensayo.db");
        Path festivos = ensayo.resolve("festivos.txt");
        System.out.println("Carpeta de ensayo: " + ensayo);

        try (var conexion = DriverManager.getConnection("jdbc:sqlite:" + base);
             var sql = conexion.createStatement()) {
            sql.execute("""
                    CREATE TABLE empleado (id INTEGER PRIMARY KEY, nombre TEXT,
                        apellidos TEXT, jornada_semanal REAL, horas_anuales REAL)
                    """);
            sql.execute("""
                    CREATE TABLE registro_horas (
                        empleado_id INTEGER, fecha TEXT, dia_semana TEXT,
                        hora_entrada TEXT, hora_salida TEXT, minutos_descanso INTEGER,
                        horas_complementarias REAL, tipo_dia TEXT, observaciones TEXT,
                        hora_entrada_real TEXT, hora_salida_real TEXT,
                        PRIMARY KEY (empleado_id, fecha))
                    """);
            sql.execute("INSERT INTO empleado VALUES (1, 'Persona', 'De Prueba', 20, 900)");
            sql.execute("""
                    INSERT INTO registro_horas VALUES
                    (1, '2027-01-04', 'Lunes', '08:00', '12:00', 0, 0.5,
                     'TRABAJO', 'Turno ficticio', '08:00', '12:30')
                    """);
        }
        Files.writeString(festivos, "2027-01-01 = Año Nuevo\n");

        ServicioCopiasSeguridad servicio = new ServicioCopiasSeguridad(
                base, festivos, ensayo.resolve("CopiasSeguridad"));
        Path copia = servicio.crearCopia(TipoCopia.MANUAL);
        System.out.println("ZIP creado: " + copia);
        if (!servicio.validarCopia(copia)) {
            throw new IllegalStateException("La copia de ensayo no ha superado la validación.");
        }
        System.out.println("Copia válida: estructura, metadatos, SHA-256 y SQLite correctos.");
        try (ZipFile zip = new ZipFile(copia.toFile())) {
            zip.stream().forEach(entrada -> System.out.println("  " + entrada.getName()));
        }
        // Simular una rota errónea y comprobar la vuelta a ambos estados.
        try (var conexion = DriverManager.getConnection("jdbc:sqlite:" + base);
             var sql = conexion.createStatement()) {
            sql.executeUpdate("UPDATE registro_horas SET fecha='2026-01-04', horas_complementarias=2");
        }
        Files.delete(festivos);
        Path previa = servicio.restaurarCopia(copia);
        comprobarTurno(base, "2027-01-04", 0.5);
        if (!Files.readString(festivos).equals("2027-01-01 = Año Nuevo\n")
                || !servicio.validarCopia(previa)) {
            throw new AssertionError("No coinciden los festivos o falla la copia previa.");
        }
        System.out.println("Restaurado enero de 2027. Copia previa: " + previa);
        servicio.restaurarCopia(previa);
        comprobarTurno(base, "2026-01-04", 2);
        if (!Files.notExists(festivos)) {
            throw new AssertionError("La copia previa no tenía festivos.");
        }
        System.out.println("Deshacer correcto: vuelve el estado de ensayo de 2026 sin festivos.");
        System.out.println("Puedes borrar la carpeta de ensayo después de revisar el ZIP.");
    }

    private static void comprobarTurno(Path base, String fecha, double horas) throws Exception {
        try (var conexion = DriverManager.getConnection("jdbc:sqlite:" + base);
             var sql = conexion.createStatement();
             var turno = sql.executeQuery("SELECT * FROM registro_horas")) {
            if (!turno.next() || !fecha.equals(turno.getString("fecha"))
                    || horas != turno.getDouble("horas_complementarias")
                    || !"12:30".equals(turno.getString("hora_salida_real")) || turno.next()) {
                throw new AssertionError("No se recuperó el turno esperado de " + fecha);
            }
        }
    }
}
