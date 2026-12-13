/*
 * Click nbfs://nbhost/SystemFileSystem/Templates/Licenses/license-default.txt to change this license
 * Click nbfs://nbhost/SystemFileSystem/Templates/Classes/Class.java to edit this template
 */
package com.mycompany.apphorario;

/**
 *
 * @author pablo
 */

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;


public class BaseDeDatos {
    //Nombre del archivo de la base de datos que se creará en el proyecto
    private static final String URL_BD = "jdbc:sqlite:primark_horarios.db";
    
    //Método para obtener la conexión
    public static Connection conectar() {
        Connection conn = null;
        try {
            conn = DriverManager.getConnection(URL_BD);
            System.out.println("Conexión a SQLite establecida con éxito");
        } catch (SQLException e) {
            System.out.println("Error al conectar con al base de datos: " + e.getMessage());
        }
        return conn;
    }
    
    //Método para inicializar las tablas (Empleado y Registro de Horas)
    public static void inicializarBaseDeDatos() {
        String sql = "CREATE TABLE IF NOT EXISTS registro_horas ("
                + "empleado_id INTEGER, "
                + "fecha TEXT, "
                + "dia_semana TEXT, "
                + "hora_entrada TEXT, "
                + "hora_salida TEXT, "
                + "minutos_descanso INTEGER, "
                + "horas_complementarias REAL, "
                + "tipo_dia TEXT, "
                + "observaciones TEXT, "
                + "hora_entrada_real TEXT, "
                + "hora_salida_real TEXT, "
                + "PRIMARY KEY (empleado_id, fecha)"
                + ");";

        String sqlEmpleado = "CREATE TABLE IF NOT EXISTS empleado ("
                + "id INTEGER PRIMARY KEY, "
                + "nombre TEXT, "
                + "apellidos TEXT, "
                + "jornada_semanal REAL, "
                + "horas_anuales REAL"
                + ");";

        try (Connection conn = conectar(); Statement stmt = conn.createStatement()) {
            stmt.execute(sql);
            stmt.execute(sqlEmpleado);

            System.out.println("Base de datos inicializada o actualizada correctamente.");
        } catch (SQLException e) {
            System.out.println("Error al inicializar la base de datos: " + e.getMessage());
        }
    }

    //Método para guardar o actualizar la ficha de empleado
    public static void guardarOActualizarEmpleado(Trabajador t) {
        java.util.Objects.requireNonNull(
                t,
                "El trabajador no puede ser null."
        );

        if (t.getId() <= 0) {
            throw new IllegalArgumentException(
                    "El identificador del trabajador no es válido."
            );
        }

        String sqlUpdate = "UPDATE empleado SET "
                + "nombre = ?, apellidos = ?, "
                + "jornada_semanal = ?, horas_anuales = ? "
                + "WHERE id = ?";

        String sqlInsert = "INSERT INTO empleado "
                + "(nombre, apellidos, jornada_semanal, "
                + "horas_anuales, id) "
                + "VALUES (?, ?, ?, ?, ?)";

        try (Connection conn = conectar()) {
            if (conn == null) {
                throw new SQLException(
                        "No se ha podido conectar con la base de datos."
                );
            }

            conn.setAutoCommit(false);

            try {
                int actualizados;

                try (PreparedStatement pstmt
                        = conn.prepareStatement(sqlUpdate)) {

                    pstmt.setString(1, t.getNombre());
                    pstmt.setString(2, t.getApellidos());
                    pstmt.setDouble(3, t.getJornadaSemanal());
                    pstmt.setDouble(4, t.getHorasAnuales());
                    pstmt.setInt(5, t.getId());

                    actualizados = pstmt.executeUpdate();
                }

                if (actualizados == 0) {
                    try (PreparedStatement pstmt
                            = conn.prepareStatement(sqlInsert)) {

                        pstmt.setString(1, t.getNombre());
                        pstmt.setString(2, t.getApellidos());
                        pstmt.setDouble(3, t.getJornadaSemanal());
                        pstmt.setDouble(4, t.getHorasAnuales());
                        pstmt.setInt(5, t.getId());

                        pstmt.executeUpdate();
                    }
                }

                conn.commit();

            } catch (SQLException e) {
                try {
                    conn.rollback();
                } catch (SQLException errorRollback) {
                    e.addSuppressed(errorRollback);
                }

                throw e;
            }

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "No se han podido guardar los datos del trabajador.",
                    e
            );
        }
    }

    //Método para cargar los datos del empleado guardados en SQLLite
    public static Trabajador obtenerEmpleado() {
        String sql = "SELECT * FROM empleado LIMIT 1";
        try (Connection conn = conectar();
            PreparedStatement pstmt = conn.prepareStatement(sql);
            ResultSet rs = pstmt.executeQuery()) {
        
            if (rs.next()) {
                return new Trabajador(
                    rs.getInt("id"),
                    rs.getString("nombre"),
                    rs.getString("apellidos"),
                    rs.getDouble("jornada_semanal"),
                    rs.getDouble("horas_anuales")
                );
            }
        } catch (SQLException e) {
            System.out.println("Error al obtener empleado: " + e.getMessage());
        }
        return null; // Si aún no se ha guardado ningún empleado
    }
    
    // NUEVO: Método para guardar o actualizar un turno importado desde el PDF
    public static void guardarOActualizarTurno(RegistroTurno turno) {
        // 1. Comprobar si el turno ya existe
        boolean existe = false;
        String sqlCheck = "SELECT 1 FROM registro_horas WHERE empleado_id = ? AND fecha = ?";
        try (Connection conn = conectar(); PreparedStatement pstmtCheck = conn.prepareStatement(sqlCheck)) {
            pstmtCheck.setInt(1, turno.getEmpleadoId());
            pstmtCheck.setString(2, turno.getFecha().toString());
            try (ResultSet rs = pstmtCheck.executeQuery()) {
                if (rs.next()) existe = true;
            }
        } catch (SQLException e) {
            System.out.println("Error al comprobar turno: " + e.getMessage());
        }

        // 2. Preparar los Strings (para manejar los posibles nulos del PDF)
        String entradaStr = (turno.getHoraEntrada() != null) ? turno.getHoraEntrada().toString() : null;
        String salidaStr = (turno.getHoraSalida() != null) ? turno.getHoraSalida().toString() : null;

        if (existe) {
            // Actualizamos únicamente los datos del horario planificado.
            // Conservamos las horas reales y las complementarias existentes.
            String sqlUpdate = "UPDATE registro_horas SET "
                    + "hora_entrada = ?, hora_salida = ?, minutos_descanso = ?, "
                    + "tipo_dia = ? "
                    + "WHERE empleado_id = ? AND fecha = ?";

            try (Connection conn = conectar(); PreparedStatement pstmt = conn.prepareStatement(sqlUpdate)) {

                pstmt.setString(1, entradaStr);
                pstmt.setString(2, salidaStr);
                pstmt.setInt(3, turno.getMinutosDescanso());
                pstmt.setString(4, turno.getTipoDia());
                pstmt.setInt(5, turno.getEmpleadoId());
                pstmt.setString(6, turno.getFecha().toString());

                pstmt.executeUpdate();

            } catch (SQLException e) {
                System.out.println(
                        "Error al actualizar turno desde PDF: " + e.getMessage()
                );
            }
        } else {
            // INSERT para nuevos turnos que no existían en la BDD
            String sqlInsert = "INSERT INTO registro_horas ("
                    + "empleado_id, fecha, dia_semana, hora_entrada, hora_salida, "
                    + "minutos_descanso, horas_complementarias, tipo_dia, observaciones, "
                    + "hora_entrada_real, hora_salida_real) "
                    + "VALUES (?, ?, ?, ?, ?, ?, 0.0, ?, ?, NULL, NULL)";

            try (Connection conn = conectar(); PreparedStatement pstmt = conn.prepareStatement(sqlInsert)) {
                pstmt.setInt(1, turno.getEmpleadoId());
                pstmt.setString(2, turno.getFecha().toString());
                pstmt.setString(3, turno.getDiaSemana());
                pstmt.setString(4, entradaStr);
                pstmt.setString(5, salidaStr);
                pstmt.setInt(6, turno.getMinutosDescanso());
                pstmt.setString(7, turno.getTipoDia());
                pstmt.setString(8, turno.getObservaciones());
                pstmt.executeUpdate();
            } catch (SQLException e) {
                System.out.println("Error al insertar turno desde PDF: " + e.getMessage());
            }
        }
    }
   
    public static class ResumenJornada {
        public double horasTotalesTrabajadas = 0.0;
        public int diasTrabajados = 0;
        public double horasIrregularesPos = 0.0;
        public double porcentajeIrregulares = 0.0;
        public double horasComplementarias = 0.0;
        public int sabadosLibres = 0;
        public int festivosTrabajados = 0;
        public int diasVacaciones = 0;
    }

    public static class ResumenPeriodo {

        public double horasPlanificadas = 0.0;
        public double horasEfectivas = 0.0;
        public int diasTrabajados = 0;

        public double horasIrregularesPos = 0.0;
        public int sabadosLibres = 0;
        public int festivosTrabajados = 0;
        public int diasVacaciones = 0;

        // Conservamos el acumulador existente.
        // No representa el intervalo de nómina 13–12.
        public double horasComplementarias = 0.0;
    }

    /**
     * Calcula los indicadores del periodo. Los turnos deben llegar filtrados
     * por empleado, año y mes.
     */
    public static ResumenPeriodo calcularResumenPeriodo(
            java.util.List<RegistroTurno> turnos,
            Trabajador empleado) {

        java.util.Objects.requireNonNull(
                turnos,
                "La lista de turnos no puede ser null."
        );

        java.util.Objects.requireNonNull(
                empleado,
                "El trabajador no puede ser null."
        );

        ResumenPeriodo resumen = new ResumenPeriodo();

        double horasPrevistasDiarias
                = obtenerHorasPrevistasDiarias(empleado);

        for (RegistroTurno turno : turnos) {
            String tipo = turno.getTipoDia();
            LocalDate fecha = turno.getFecha();

            resumen.horasComplementarias
                    += turno.getHorasComplementarias();

            // Vacaciones registradas en el periodo.
            if ("VACACIONES".equals(tipo)) {
                resumen.diasVacaciones++;
            }

            // Mismo criterio que el cálculo anual existente.
            if (fecha != null
                    && fecha.getDayOfWeek()
                    == java.time.DayOfWeek.SATURDAY
                    && !"VACACIONES".equals(tipo)
                    && ("LIBRE".equals(tipo)
                    || turno.getHoraEntrada() == null)) {

                resumen.sabadosLibres++;
            }

            if (!"NORMAL".equals(tipo)) {
                continue;
            }

            double horasOriginales
                    = turno.calcularHorasOriginales();

            double horasEfectivas
                    = turno.calcularHorasEfectivas();

            resumen.horasPlanificadas += horasOriginales;
            resumen.horasEfectivas += horasEfectivas;

            if (horasEfectivas > 0) {
                resumen.diasTrabajados++;
            }

            // Las irregulares se calculan sobre el horario original.
            if (horasOriginales > horasPrevistasDiarias) {
                resumen.horasIrregularesPos
                        += horasOriginales - horasPrevistasDiarias;
            }

            // Un domingo que también sea festivo cuenta una sola vez.
            if (fecha != null
                    && turno.getHoraEntrada() != null) {

                boolean esDomingo
                        = fecha.getDayOfWeek()
                        == java.time.DayOfWeek.SUNDAY;

                boolean esFestivo
                        = GestorFestivos.esFestivo(fecha);

                if (esDomingo || esFestivo) {
                    resumen.festivosTrabajados++;
                }
            }
        }

        return resumen;
    }

    
    public static void actualizarHorasComplementarias(int empleadoId, String fechaStr, double horasCompl) {
        String sql = "UPDATE registro_horas SET horas_complementarias = ? WHERE empleado_id = ? AND fecha = ?";

        try (Connection conn = conectar(); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setDouble(1, horasCompl);
            pstmt.setInt(2, empleadoId);
            pstmt.setString(3, fechaStr);

            int filasAfectadas = pstmt.executeUpdate();
            if (filasAfectadas > 0) {
                System.out.println("Horas complementarias (" + horasCompl + " h) actualizadas para la fecha: " + fechaStr);
            } else {
                System.out.println("No se encontró ningún turno registrado en la fecha: " + fechaStr);
            }
        } catch (SQLException e) {
            System.out.println("Error al actualizar horas complementarias: " + e.getMessage());
        }
    }
    
    // NUEVO MÉTODO: Extrae los años únicos para el combobox de filtrado
    public static java.util.List<String> obtenerAniosDisponibles(int empleadoId) {
        java.util.List<String> anios = new java.util.ArrayList<>();
        
        // strftime('%Y', fecha) extrae solo el año (ej: 2026) de la fecha completa (2026-11-02)
        String sql = "SELECT DISTINCT strftime('%Y', fecha) AS anio FROM registro_horas "
                   + "WHERE empleado_id = ? AND fecha IS NOT NULL "
                   + "ORDER BY anio DESC";

        try (Connection conn = conectar(); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, empleadoId);
            try (ResultSet rs = pstmt.executeQuery()) {
                while (rs.next()) {
                    String anio = rs.getString("anio");
                    if (anio != null && !anio.isEmpty()) {
                        anios.add(anio);
                    }
                }
            }
        } catch (SQLException e) {
            System.out.println("Error al obtener los años disponibles: " + e.getMessage());
        }
        
        return anios;
    }

    
    private static double obtenerHorasPrevistasDiarias(
            Trabajador empleado) {

        double jornadaSemanal = empleado.getJornadaSemanal();

        if (jornadaSemanal == 12.0
                || jornadaSemanal == 30.0) {
            return 6.0;
        }

        if (jornadaSemanal == 20.0
                || jornadaSemanal == 25.0) {
            return 5.0;
        }

        return 8.0;
    }


    public static ResumenJornada calcularResumenAnual(Trabajador empleado, String anioFiltro) {
        ResumenJornada resumen = new ResumenJornada();
        if (empleado == null) {
            return resumen;
        }
        if (anioFiltro == null
                || !anioFiltro.matches("[0-9]{4}")) {

            throw new IllegalArgumentException(
                    "El control anual necesita un año concreto."
            );
        }

        double horasPrevistasDiarias
                = obtenerHorasPrevistasDiarias(empleado);

        // Ya no hay SQL aquí: pedimos la lista de turnos y la recorremos
        for (RegistroTurno turno : obtenerTurnos(empleado.getId(), anioFiltro)) {

            double horasCompl = turno.getHorasComplementarias();
            double horasOriginales = turno.calcularHorasOriginales();

            // CONDICIÓN CORREGIDA: Exclusivamente días NORMALES con horas planificadas válidas
            if ("NORMAL".equals(turno.getTipoDia()) && horasOriginales > 0) {

                // 1. Horas base planificadas (sin horas complementarias) para comparar con el contrato anual
                resumen.horasTotalesTrabajadas += horasOriginales;
                resumen.diasTrabajados++;

                // 2. Control estricto de horas irregulares frente a la jornada diaria prevista
                /**
                 * Consultado con RRHH. Las horas irregulares solo se calculan
                 * con los días trabajados no afectan festivos ni días libres
                 * adicionales. Solo se calcula la diferencia con la jornada
                 * prevista
                 */
                if (horasOriginales > horasPrevistasDiarias) {
                    resumen.horasIrregularesPos += (horasOriginales - horasPrevistasDiarias);
                } 
            }

            // Acumulador global de horas complementarias
            resumen.horasComplementarias += horasCompl;

            // Recuento de sábados libres (excluyendo días de vacaciones)
            if (turno.getFecha() != null && turno.getFecha().getDayOfWeek() == java.time.DayOfWeek.SATURDAY) {
                if (!"VACACIONES".equals(turno.getTipoDia())) {
                    if ("LIBRE".equals(turno.getTipoDia()) || turno.getHoraEntrada() == null) {
                        resumen.sabadosLibres++;
                    }
                }
            }

            // Festivos y Domingos trabajados
            if ("NORMAL".equals(turno.getTipoDia()) && turno.getHoraEntrada() != null && turno.getFecha() != null) {
                boolean esDomingo = (turno.getFecha().getDayOfWeek() == java.time.DayOfWeek.SUNDAY);
                boolean esFestivoFichero = GestorFestivos.esFestivo(turno.getFecha());

                if (esDomingo || esFestivoFichero) {
                    resumen.festivosTrabajados++;
                }
            }

            // Dias de vacaciones asignados
            if ("VACACIONES".equals(turno.getTipoDia())) {
                resumen.diasVacaciones++;
            }

        }

        // Calculo del porcentaje anual de horas irregulares
        /* Consultado con RRHH. Según el estatuto de los trabajadores el máximos de horas irregulares es el 10% de las horas anuales
         * Pero esto incluye las positivas y las negativas. Primark calcula el porcentaje solo hasta el 5% y solo con las positivas.
         */
        
        if (empleado.getHorasAnuales() > 0) {
            resumen.porcentajeIrregulares = (resumen.horasIrregularesPos / empleado.getHorasAnuales()) * 100;
        }

        return resumen;
    }
    
    
    // Extrae todos los turnos del año seleccionado para exportarlos (Para la conexión con CALENDAR)
    public static java.util.List<RegistroTurno> obtenerTurnosParaExportar(int empleadoId, String anioFiltro) {
        return obtenerTurnos(empleadoId, anioFiltro);
    }
    
    // Convierte el texto guardado en SQLite en una hora (o null si no hay hora)
    private static java.time.LocalTime parseHora(String texto) {
        if (texto == null || texto.isEmpty() || texto.equals("null")) return null;
        return java.time.LocalTime.parse(texto);
    }

    // Convierte la fila ACTUAL de un ResultSet en un objeto RegistroTurno.
    // Es el único sitio del programa donde se leen las columnas de registro_horas.
    private static RegistroTurno mapearTurno(ResultSet rs) throws SQLException {
        RegistroTurno turno = new RegistroTurno();
        turno.setEmpleadoId(rs.getInt("empleado_id"));
        String fechaStr = rs.getString("fecha");
        if (fechaStr != null) turno.setFecha(LocalDate.parse(fechaStr));
        turno.setDiaSemana(rs.getString("dia_semana"));
        turno.setHoraEntrada(parseHora(rs.getString("hora_entrada")));
        turno.setHoraSalida(parseHora(rs.getString("hora_salida")));
        turno.setHoraEntradaReal(parseHora(rs.getString("hora_entrada_real")));
        turno.setHoraSalidaReal(parseHora(rs.getString("hora_salida_real")));
        turno.setMinutosDescanso(rs.getInt("minutos_descanso"));
        turno.setHorasComplementarias(rs.getDouble("horas_complementarias"));
        turno.setTipoDia(rs.getString("tipo_dia"));
        turno.setObservaciones(rs.getString("observaciones"));
        return turno;
    }

    // Devuelve todos los turnos de un empleado, filtrados por año ("Todos" = sin filtro)
// Mantiene la compatibilidad con el resumen y las exportaciones.
public static java.util.List<RegistroTurno> obtenerTurnos(
        int empleadoId, String anioFiltro) {

    return obtenerTurnos(empleadoId, anioFiltro, 0);
}

/**
 * Obtiene los turnos de un empleado.
 *
 * @param empleadoId identificador del empleado
 * @param anioFiltro año seleccionado o "Todos"
 * @param mesFiltro 0 = todos los meses; 1 a 12 = mes concreto
 */
    public static java.util.List<RegistroTurno> obtenerTurnos(int empleadoId, String anioFiltro, int mesFiltro) {

        if (mesFiltro < 0 || mesFiltro > 12) {
            throw new IllegalArgumentException(
                    "El mes debe estar entre 0 y 12."
            );
        }

        java.util.List<RegistroTurno> turnos
                = new java.util.ArrayList<>();

        boolean filtrarAnio = anioFiltro != null
                && !"Todos".equals(anioFiltro);

        String sql = "SELECT * FROM registro_horas "
                + "WHERE empleado_id = ?";

        String patronFecha = null;

        if (filtrarAnio) {
            if (mesFiltro == 0) {
                patronFecha = anioFiltro + "-%";
            } else {
                patronFecha = String.format(
                        java.util.Locale.ROOT,
                        "%s-%02d-%%",
                        anioFiltro,
                        mesFiltro
                );
            }

            sql += " AND fecha LIKE ?";
        }

        sql += " ORDER BY fecha ASC";

        try (Connection conn = conectar()) {
            if (conn == null) {
                throw new SQLException(
                        "No se ha podido conectar con la base de datos."
                );
            }

            try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
                pstmt.setInt(1, empleadoId);

                if (filtrarAnio) {
                    pstmt.setString(2, patronFecha);
                }

                try (ResultSet rs = pstmt.executeQuery()) {
                    while (rs.next()) {
                        turnos.add(mapearTurno(rs));
                    }
                }
            }

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "No se han podido cargar los turnos.", e
            );
        }

        return turnos;
    }

    // Lee UN turno concreto de la base de datos (o null si no existe)
    public static RegistroTurno obtenerTurno(int empleadoId, LocalDate fecha) {
        String sql = "SELECT * FROM registro_horas WHERE empleado_id = ? AND fecha = ?";
        try (Connection conn = conectar(); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, empleadoId);
            pstmt.setString(2, fecha.toString());
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) return mapearTurno(rs);
            }
        } catch (SQLException e) {
            System.out.println("Error al obtener el turno: " + e.getMessage());
        }
        return null;
    }

    // Guarda las modificaciones realizadas manualmente en un turno existente.
    // Permite editar también las horas reales, complementarias y observaciones.
    // La importación desde PDF conserva esos datos manuales.
    public static void actualizarTurnoManual(RegistroTurno turno) {
        String sql = "UPDATE registro_horas SET "
                + "hora_entrada = ?, hora_salida = ?, "
                + "hora_entrada_real = ?, hora_salida_real = ?, "
                + "minutos_descanso = ?, horas_complementarias = ?, "
                + "tipo_dia = ?, observaciones = ? "
                + "WHERE empleado_id = ? AND fecha = ?";
        try (Connection conn = conectar(); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setString(1, turno.getHoraEntrada() != null ? turno.getHoraEntrada().toString() : null);
            pstmt.setString(2, turno.getHoraSalida() != null ? turno.getHoraSalida().toString() : null);
            pstmt.setString(3, turno.getHoraEntradaReal() != null ? turno.getHoraEntradaReal().toString() : null);
            pstmt.setString(4, turno.getHoraSalidaReal() != null ? turno.getHoraSalidaReal().toString() : null);
            pstmt.setInt(5, turno.getMinutosDescanso());
            pstmt.setDouble(6, turno.getHorasComplementarias());
            pstmt.setString(7, turno.getTipoDia());
            pstmt.setString(8, turno.getObservaciones());
            pstmt.setInt(9, turno.getEmpleadoId());
            pstmt.setString(10, turno.getFecha().toString());
            pstmt.executeUpdate();
        } catch (SQLException e) {
            System.out.println("Error al actualizar el turno manualmente: " + e.getMessage());
        }
    } 
    
    /**
     * Elimina el registro completo de un empleado en una fecha.
     *
     * @return true si se ha eliminado el registro; false si no existía.
     * @throws IllegalArgumentException si los datos no son válidos.
     * @throws SQLException si falla la conexión o el borrado.
     */
    public static boolean eliminarTurno(int empleadoId, LocalDate fecha)
            throws SQLException {

        if (empleadoId <= 0) {
            throw new IllegalArgumentException(
                    "El identificador del empleado debe ser mayor que cero."
            );
        }

        if (fecha == null) {
            throw new IllegalArgumentException(
                    "Debes indicar la fecha del registro que quieres eliminar."
            );
        }

        String sql = "DELETE FROM registro_horas "
                + "WHERE empleado_id = ? AND fecha = ?";

        try (Connection conn = conectar()) {

            if (conn == null) {
                throw new SQLException(
                        "No se ha podido establecer la conexión con la base de datos."
                );
            }

            try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
                pstmt.setInt(1, empleadoId);
                pstmt.setString(2, fecha.toString());

                int filasEliminadas = pstmt.executeUpdate();

                return filasEliminadas == 1;
            }
        }
    }
    
    
    public static class ResumenNomina {
    public final LocalDate inicio;
    public final LocalDate fin;
    public final double horasComplementarias;

    public ResumenNomina(
            LocalDate inicio,
            LocalDate fin,
            double horasComplementarias) {

        this.inicio = inicio;
        this.fin = fin;
        this.horasComplementarias = horasComplementarias;
    }
}

    /**
     * Calcula las complementarias del periodo que contiene la fecha de
     * referencia: desde el día 13 hasta el día 12.
     */
    public static ResumenNomina calcularResumenNomina(
            int empleadoId, LocalDate fechaReferencia) {

        if (empleadoId <= 0) {
            throw new IllegalArgumentException(
                    "El identificador del empleado no es válido."
            );
        }

        java.util.Objects.requireNonNull(
                fechaReferencia,
                "La fecha de referencia no puede ser null."
        );
        /**
         * Calcula las complementarias del periodo que contiene la fecha de
         * referencia: desde el día 13 del mes anterior hasta el día 12 del mes actual.
         */
        LocalDate inicio;
        LocalDate fin;

        if (fechaReferencia.getDayOfMonth() <= 12) {
            inicio = fechaReferencia.minusMonths(1)
                    .withDayOfMonth(13);

            fin = fechaReferencia.withDayOfMonth(12);
        } else {
            inicio = fechaReferencia.withDayOfMonth(13);

            fin = fechaReferencia.plusMonths(1)
                    .withDayOfMonth(12);
        }

        String sql = "SELECT COALESCE("
                + "SUM(horas_complementarias), 0"
                + ") AS total "
                + "FROM registro_horas "
                + "WHERE empleado_id = ? "
                + "AND fecha >= ? AND fecha <= ?";

        try (Connection conn = conectar()) {
            if (conn == null) {
                throw new SQLException(
                        "No se ha podido conectar con la base de datos."
                );
            }

            try (PreparedStatement pstmt
                    = conn.prepareStatement(sql)) {

                pstmt.setInt(1, empleadoId);
                pstmt.setString(2, inicio.toString());
                pstmt.setString(3, fin.toString());

                try (ResultSet rs = pstmt.executeQuery()) {
                    if (!rs.next()) {
                        throw new SQLException(
                                "No se ha obtenido el resumen de nómina."
                        );
                    }

                    return new ResumenNomina(
                            inicio,
                            fin,
                            rs.getDouble("total")
                    );
                }
            }

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "No se han podido calcular las "
                    + "complementarias de nómina.",
                    e
            );
        }
    }

    /**
     * Complementarias de nómina para la selección de año y mes.
     *
     * Mes 1-12: del 13 anterior al 12 del mes elegido. Mes 0: del 13 de
     * diciembre anterior al 12 de diciembre del año elegido. Año "Todos": todos
     * los registros disponibles.
     */
    public static ResumenNomina calcularResumenNomina(
            int empleadoId,
            String anioFiltro,
            int mesFiltro) {

        if (empleadoId <= 0) {
            throw new IllegalArgumentException(
                    "El identificador del empleado no es válido."
            );
        }

        if (mesFiltro < 0 || mesFiltro > 12) {
            throw new IllegalArgumentException(
                    "El mes debe estar entre 0 y 12."
            );
        }

        boolean todosLosAnios = "Todos".equals(anioFiltro);

        LocalDate inicio = null;
        LocalDate fin = null;

        if (!todosLosAnios) {
            if (anioFiltro == null
                    || !anioFiltro.matches("[0-9]{4}")) {

                throw new IllegalArgumentException(
                        "Selecciona un año válido."
                );
            }

            int anio = Integer.parseInt(anioFiltro);

            if (mesFiltro == 0) {
                inicio = LocalDate.of(anio - 1, 12, 13);
                fin = LocalDate.of(anio, 12, 12);

            } else {
                java.time.YearMonth periodo
                        = java.time.YearMonth.of(anio, mesFiltro);

                inicio = periodo.minusMonths(1).atDay(13);
                fin = periodo.atDay(12);
            }
        }

        String sql = "SELECT COALESCE("
                + "SUM(horas_complementarias), 0"
                + ") AS total "
                + "FROM registro_horas "
                + "WHERE empleado_id = ?";

        if (!todosLosAnios) {
            sql += " AND fecha >= ? AND fecha <= ?";
        }

        try (Connection conn = conectar()) {
            if (conn == null) {
                throw new SQLException(
                        "No se ha podido conectar con la base de datos."
                );
            }

            try (PreparedStatement pstmt
                    = conn.prepareStatement(sql)) {

                pstmt.setInt(1, empleadoId);

                if (!todosLosAnios) {
                    pstmt.setString(2, inicio.toString());
                    pstmt.setString(3, fin.toString());
                }

                try (ResultSet rs = pstmt.executeQuery()) {
                    if (!rs.next()) {
                        throw new SQLException(
                                "No se ha obtenido el resumen de nómina."
                        );
                    }

                    return new ResumenNomina(
                            inicio,
                            fin,
                            rs.getDouble("total")
                    );
                }
            }

        } catch (SQLException e) {
            throw new IllegalStateException(
                    "No se han podido calcular las "
                    + "complementarias de nómina.",
                    e
            );
        }
    }

}

