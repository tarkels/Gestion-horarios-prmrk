package com.mycompany.apphorario;

import com.mycompany.apphorario.ServicioCopiasSeguridad.TipoCopia;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.HashSet;
import java.nio.file.attribute.FileTime;

/** Ejecutar con Run File en NetBeans. Solo utiliza datos ficticios. */
public class PruebaMantenimientoCopias {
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

        Path carpeta = ensayo.resolve("copias");
        var servicio = new ServicioCopiasSeguridad(base, festivos, carpeta);
        comprobar(servicio.listarCopias().isEmpty(), "Carpeta inexistente");
        var esperadas = new HashSet<Path>();
        for (TipoCopia tipo : TipoCopia.values()) {
            int limite = tipo.getLimiteConservacion().orElse(0);
            Path antigua = servicio.crearCopia(tipo);
            if (limite > 0) {
                esperadas.add(antigua);
            }
            // Separamos las fechas incluso en sistemas con reloj de baja resolución.
            Thread.sleep(50);
            for (int i = 0; i < limite; i++) {
                servicio.crearCopia(tipo);
            }
            Files.setLastModifiedTime(antigua, FileTime.fromMillis(System.currentTimeMillis() + 60000));
        }
        Path libre = carpeta.resolve("horarios_AUTOMATICA_2026-01-01_12-00-00.zip");
        servicio.crearCopia(libre, TipoCopia.AUTOMATICA);
        Path rota = Files.writeString(carpeta.resolve("roto.zip"), "No es un ZIP");
        Path parcial = Files.writeString(carpeta.resolve("pendiente.part"), "En curso");
        var inventario = servicio.revisarCopias();
        comprobar(inventario.validas().size() == 60, "Inventario inicial");
        comprobar(inventario.noVerificadas().equals(java.util.List.of(rota)), "ZIP no verificable");
        var plan = servicio.previsualizarLimpieza();
        comprobar(plan.size() == 3, "Debe sobrar una por tipo limitado");
        for (var copia : plan) {
            comprobar(esperadas.contains(copia.archivo()) && Files.exists(copia.archivo()),
                    "La vista previa debe seleccionar las más antiguas sin borrarlas");
        }
        Path modificada = plan.get(0).archivo();
        byte[] original = Files.readAllBytes(modificada);
        Files.writeString(modificada, "Daño simulado");
        esperadas.remove(modificada);
        comprobar(new HashSet<>(servicio.eliminarCopiasAntiguas(plan)).equals(esperadas),
                "Solo deben borrarse las dos que siguen siendo válidas y sobrantes");
        comprobar(Files.readString(modificada).equals("Daño simulado"), "ZIP alterado protegido");
        Files.write(modificada, original);
        comprobar(servicio.eliminarCopiasAntiguas().equals(java.util.List.of(modificada)),
                "La copia reparada vuelve a contar");
        var restantes = servicio.listarCopias();
        for (TipoCopia tipo : TipoCopia.values()) {
            long cantidad = restantes.stream().filter(c -> c.tipo() == tipo && !c.archivo().equals(libre)).count();
            comprobar(cantidad == tipo.getLimiteConservacion().orElse(1), "Límite " + tipo);
            System.out.println(tipo + ": " + cantidad);
        }
        comprobar(Files.exists(libre) && Files.exists(rota) && Files.exists(parcial), "Protegidas");
        comprobar(servicio.eliminarCopiasAntiguas().isEmpty(), "Limpieza repetida");
        System.out.println("OK: 57 válidas, incluida la personalizada. No quedan sobrantes.");
    }

    private static void comprobar(boolean correcto, String mensaje) {
        if (!correcto) {
            throw new AssertionError(mensaje);
        }
    }
}
