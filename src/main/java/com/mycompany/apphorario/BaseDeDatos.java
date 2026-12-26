package com.mycompany.apphorario;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Gestiona la persistencia en SQLite de los datos del trabajador y los
 * registros diarios de turnos, así como los cálculos de resúmenes por periodo,
 * control anual y horas complementarias de nómina.
 */
public class BaseDeDatos {

    private static final String URL_BD = "jdbc:sqlite:primark_horarios.db";
    private static final String FILTRO_TODOS = "Todos";
    private static final String TIPO_NORMAL = "NORMAL";
    private static final String TIPO_LIBRE = "LIBRE";
    private static final String TIPO_VACACIONES = "VACACIONES";
    private static final int DIA_INICIO_NOMINA = 13;
    private static final int DIA_FIN_NOMINA = 12;

    // -------------------------------------------------------------------------
    // Conexión e inicialización
    // -------------------------------------------------------------------------
    /**
     * Abre una conexión JDBC con el archivo de base de datos SQLite local.
     *
     * @return conexión activa con SQLite, o {@code null} si ocurre un error de
     * conexión.
     */
    public static Connection conectar() {
        try {
            return DriverManager.getConnection(URL_BD);
        } catch (SQLException e) {
            System.err.println("Error al conectar con la base de datos: " + e.getMessage());
            return null;
        }
    }

    /**
     * Crea las tablas {@code registro_horas} y {@code empleado} en SQLite si
     * todavía no existen.
     */
    public static void inicializarBaseDeDatos() {
        String sqlTurnos = "CREATE TABLE IF NOT EXISTS registro_horas ("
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
            stmt.execute(sqlTurnos);
            stmt.execute(sqlEmpleado);
        } catch (SQLException e) {
            System.err.println("Error al inicializar la base de datos: " + e.getMessage());
        }
    }

    // -------------------------------------------------------------------------
    // Gestión de empleados
    // -------------------------------------------------------------------------
    /**
     * Guarda o actualiza la ficha del trabajador dentro de una transacción.
     *
     * @param t trabajador con los datos a persistir.
     * @throws NullPointerException si {@code t} es {@code null}.
     * @throws IllegalArgumentException si el identificador del trabajador es
     * menor o igual a cero.
     * @throws IllegalStateException si ocurre un error SQL al guardar los
     * datos.
     */
    public static void guardarOActualizarEmpleado(Trabajador t) {
        Objects.requireNonNull(t, "El trabajador no puede ser null.");

        if (t.getId() <= 0) {
            throw new IllegalArgumentException("El identificador del trabajador no es válido.");
        }

        String sqlUpdate = "UPDATE empleado SET "
                + "nombre = ?, apellidos = ?, jornada_semanal = ?, horas_anuales = ? "
                + "WHERE id = ?";

        String sqlInsert = "INSERT INTO empleado "
                + "(nombre, apellidos, jornada_semanal, horas_anuales, id) "
                + "VALUES (?, ?, ?, ?, ?)";

        try (Connection conn = conectar()) {
            if (conn == null) {
                throw new SQLException("No se ha podido conectar con la base de datos.");
            }

            conn.setAutoCommit(false);

            try {
                int actualizados;
                try (PreparedStatement pstmt = conn.prepareStatement(sqlUpdate)) {
                    pstmt.setString(1, t.getNombre());
                    pstmt.setString(2, t.getApellidos());
                    pstmt.setDouble(3, t.getJornadaSemanal());
                    pstmt.setDouble(4, t.getHorasAnuales());
                    pstmt.setInt(5, t.getId());
                    actualizados = pstmt.executeUpdate();
                }

                if (actualizados == 0) {
                    try (PreparedStatement pstmt = conn.prepareStatement(sqlInsert)) {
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
            throw new IllegalStateException("No se han podido guardar los datos del trabajador.", e);
        }
    }

    /**
     * Obtiene el trabajador configurado en la base de datos.
     *
     * @return instancia de {@link Trabajador}, o {@code null} si aún no hay
     * ninguno guardado.
     */
    public static Trabajador obtenerEmpleado() {
        String sql = "SELECT * FROM empleado LIMIT 1";
        try (Connection conn = conectar(); PreparedStatement pstmt = conn.prepareStatement(sql); ResultSet rs = pstmt.executeQuery()) {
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
            System.err.println("Error al obtener empleado: " + e.getMessage());
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Gestión de turnos (CRUD y consultas)
    // -------------------------------------------------------------------------
    /**
     * Inserta un turno importado desde PDF o actualiza únicamente su horario
     * planificado si ya existía, conservando horas reales, complementarias y
     * observaciones introducidas manualmente.
     *
     * @param turno registro de turno obtenido del cuadrante.
     */
    public static void guardarOActualizarTurno(RegistroTurno turno) {
        boolean existe = false;
        String sqlCheck = "SELECT 1 FROM registro_horas WHERE empleado_id = ? AND fecha = ?";

        try (Connection conn = conectar(); PreparedStatement pstmtCheck = conn.prepareStatement(sqlCheck)) {
            pstmtCheck.setInt(1, turno.getEmpleadoId());
            pstmtCheck.setString(2, turno.getFecha().toString());
            try (ResultSet rs = pstmtCheck.executeQuery()) {
                existe = rs.next();
            }
        } catch (SQLException e) {
            System.err.println("Error al comprobar turno: " + e.getMessage());
        }

        String entradaStr = (turno.getHoraEntrada() != null) ? turno.getHoraEntrada().toString() : null;
        String salidaStr = (turno.getHoraSalida() != null) ? turno.getHoraSalida().toString() : null;

        if (existe) {
            String sqlUpdate = "UPDATE registro_horas SET "
                    + "hora_entrada = ?, hora_salida = ?, minutos_descanso = ?, tipo_dia = ? "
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
                System.err.println("Error al actualizar turno desde PDF: " + e.getMessage());
            }
        } else {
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
                System.err.println("Error al insertar turno desde PDF: " + e.getMessage());
            }
        }
    }

    /**
     * Guarda todas las modificaciones realizadas manualmente sobre un turno
     * existente, incluyendo horario real, complementarias y observaciones.
     *
     * @param turno registro de turno actualizado.
     */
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
            System.err.println("Error al actualizar el turno manualmente: " + e.getMessage());
        }
    }

    /**
     * Actualiza únicamente el valor de horas complementarias de un día
     * concreto.
     *
     * @param empleadoId identificador del empleado.
     * @param fechaStr fecha en formato ISO ({@code yyyy-MM-dd}).
     * @param horasCompl cantidad de horas complementarias a registrar.
     */
    public static void actualizarHorasComplementarias(int empleadoId, String fechaStr, double horasCompl) {
        String sql = "UPDATE registro_horas SET horas_complementarias = ? WHERE empleado_id = ? AND fecha = ?";

        try (Connection conn = conectar(); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setDouble(1, horasCompl);
            pstmt.setInt(2, empleadoId);
            pstmt.setString(3, fechaStr);
            pstmt.executeUpdate();
        } catch (SQLException e) {
            System.err.println("Error al actualizar horas complementarias: " + e.getMessage());
        }
    }

    /**
     * Elimina el registro completo de un empleado en una fecha determinada.
     *
     * @param empleadoId identificador del empleado.
     * @param fecha fecha del registro que se desea eliminar.
     * @return {@code true} si se eliminó el registro; {@code false} si no
     * existía.
     * @throws IllegalArgumentException si el identificador es inválido o la
     * fecha es {@code null}.
     * @throws SQLException si falla la conexión o la operación de borrado.
     */
    public static boolean eliminarTurno(int empleadoId, LocalDate fecha) throws SQLException {
        if (empleadoId <= 0) {
            throw new IllegalArgumentException("El identificador del empleado debe ser mayor que cero.");
        }
        if (fecha == null) {
            throw new IllegalArgumentException("Debes indicar la fecha del registro que quieres eliminar.");
        }

        String sql = "DELETE FROM registro_horas WHERE empleado_id = ? AND fecha = ?";

        try (Connection conn = conectar()) {
            if (conn == null) {
                throw new SQLException("No se ha podido establecer la conexión con la base de datos.");
            }
            try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
                pstmt.setInt(1, empleadoId);
                pstmt.setString(2, fecha.toString());
                return pstmt.executeUpdate() == 1;
            }
        }
    }

    /**
     * Recupera un turno concreto de la base de datos.
     *
     * @param empleadoId identificador del empleado.
     * @param fecha fecha del turno a consultar.
     * @return instancia de {@link RegistroTurno}, o {@code null} si no existe.
     */
    public static RegistroTurno obtenerTurno(int empleadoId, LocalDate fecha) {
        String sql = "SELECT * FROM registro_horas WHERE empleado_id = ? AND fecha = ?";
        try (Connection conn = conectar(); PreparedStatement pstmt = conn.prepareStatement(sql)) {
            pstmt.setInt(1, empleadoId);
            pstmt.setString(2, fecha.toString());
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return mapearTurno(rs);
                }
            }
        } catch (SQLException e) {
            System.err.println("Error al obtener el turno: " + e.getMessage());
        }
        return null;
    }

    /**
     * Obtiene todos los turnos de un empleado filtrados por año.
     *
     * @param empleadoId identificador del empleado.
     * @param anioFiltro año en formato {@code yyyy} o {@code "Todos"} para no
     * filtrar.
     * @return lista ordenada cronológicamente de turnos encontrados.
     */
    public static List<RegistroTurno> obtenerTurnos(int empleadoId, String anioFiltro) {
        return obtenerTurnos(empleadoId, anioFiltro, 0);
    }

    /**
     * Obtiene los turnos de un empleado filtrados por año y, opcionalmente, por
     * mes.
     *
     * @param empleadoId identificador del empleado.
     * @param anioFiltro año seleccionado ({@code yyyy}) o {@code "Todos"}.
     * @param mesFiltro {@code 0} para todos los meses, o un valor de {@code 1}
     * a {@code 12}.
     * @return lista ordenada cronológicamente de turnos encontrados.
     * @throws IllegalArgumentException si {@code mesFiltro} no está entre 0 y
     * 12.
     * @throws IllegalStateException si ocurre un error al consultar SQLite.
     */
    public static List<RegistroTurno> obtenerTurnos(int empleadoId, String anioFiltro, int mesFiltro) {
        if (mesFiltro < 0 || mesFiltro > 12) {
            throw new IllegalArgumentException("El mes debe estar entre 0 y 12.");
        }

        List<RegistroTurno> turnos = new ArrayList<>();
        boolean filtrarAnio = anioFiltro != null && !FILTRO_TODOS.equals(anioFiltro);

        String sql = "SELECT * FROM registro_horas WHERE empleado_id = ?";
        String patronFecha = null;

        if (filtrarAnio) {
            patronFecha = (mesFiltro == 0)
                    ? anioFiltro + "-%"
                    : String.format(Locale.ROOT, "%s-%02d-%%", anioFiltro, mesFiltro);
            sql += " AND fecha LIKE ?";
        }
        sql += " ORDER BY fecha ASC";

        try (Connection conn = conectar()) {
            if (conn == null) {
                throw new SQLException("No se ha podido conectar con la base de datos.");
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
            throw new IllegalStateException("No se han podido cargar los turnos.", e);
        }

        return turnos;
    }

    /**
     * Alias de {@link #obtenerTurnos(int, String)} utilizado para exportar
     * turnos a calendarios externos.
     *
     * @param empleadoId identificador del empleado.
     * @param anioFiltro año en formato {@code yyyy} o {@code "Todos"}.
     * @return lista de turnos del periodo indicado.
     */
    public static List<RegistroTurno> obtenerTurnosParaExportar(int empleadoId, String anioFiltro) {
        return obtenerTurnos(empleadoId, anioFiltro);
    }

    /**
     * Devuelve los años distintos que contienen registros para un empleado,
     * ordenados de más reciente a más antiguo.
     *
     * @param empleadoId identificador del empleado.
     * @return lista de años en formato {@code yyyy}.
     */
    public static List<String> obtenerAniosDisponibles(int empleadoId) {
        List<String> anios = new ArrayList<>();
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
            System.err.println("Error al obtener los años disponibles: " + e.getMessage());
        }

        return anios;
    }

    // -------------------------------------------------------------------------
    // Cálculos y resúmenes
    // -------------------------------------------------------------------------
    /**
     * Calcula los indicadores agregados para una lista de turnos ya filtrada
     * por empleado, año y mes.
     *
     * @param turnos lista de turnos del periodo.
     * @param empleado trabajador propietario de los turnos.
     * @return resumen con horas planificadas, efectivas, irregulares y conteos
     * de días.
     * @throws NullPointerException si {@code turnos} o {@code empleado} son
     * {@code null}.
     */
    public static ResumenPeriodo calcularResumenPeriodo(List<RegistroTurno> turnos, Trabajador empleado) {
        Objects.requireNonNull(turnos, "La lista de turnos no puede ser null.");
        Objects.requireNonNull(empleado, "El trabajador no puede ser null.");

        ResumenPeriodo resumen = new ResumenPeriodo();
        double horasPrevistasDiarias = obtenerHorasPrevistasDiarias(empleado);

        for (RegistroTurno turno : turnos) {
            String tipo = turno.getTipoDia();
            LocalDate fecha = turno.getFecha();

            resumen.horasComplementarias += turno.getHorasComplementarias();

            if (TIPO_VACACIONES.equals(tipo)) {
                resumen.diasVacaciones++;
            }

            if (fecha != null
                    && fecha.getDayOfWeek() == DayOfWeek.SATURDAY
                    && !TIPO_VACACIONES.equals(tipo)
                    && (TIPO_LIBRE.equals(tipo) || turno.getHoraEntrada() == null)) {
                resumen.sabadosLibres++;
            }

            if (!TIPO_NORMAL.equals(tipo)) {
                continue;
            }

            double horasOriginales = turno.calcularHorasOriginales();
            double horasEfectivas = turno.calcularHorasEfectivas();

            resumen.horasPlanificadas += horasOriginales;
            resumen.horasEfectivas += horasEfectivas;

            if (horasEfectivas > 0) {
                resumen.diasTrabajados++;
            }

            // Las irregulares se calculan únicamente sobre el horario planificado original.
            if (horasOriginales > horasPrevistasDiarias) {
                resumen.horasIrregularesPos += horasOriginales - horasPrevistasDiarias;
            }

            // Un domingo que coincida con festivo se contabiliza una sola vez.
            if (fecha != null && turno.getHoraEntrada() != null) {
                boolean esDomingo = fecha.getDayOfWeek() == DayOfWeek.SUNDAY;
                if (esDomingo || GestorFestivos.esFestivo(fecha)) {
                    resumen.festivosTrabajados++;
                }
            }
        }

        return resumen;
    }

    /**
     * Calcula el resumen de control anual de jornada para un trabajador y un
     * año concreto.
     *
     * @param empleado trabajador sobre el que se realiza el cálculo.
     * @param anioFiltro año concreto en formato {@code yyyy}.
     * @return resumen anual de horas, días trabajados, festivos e irregulares.
     * @throws IllegalArgumentException si {@code anioFiltro} no es un año de 4
     * dígitos.
     */
    public static ResumenJornada calcularResumenAnual(Trabajador empleado, String anioFiltro) {
        ResumenJornada resumen = new ResumenJornada();
        if (empleado == null) {
            return resumen;
        }
        if (anioFiltro == null || !anioFiltro.matches("[0-9]{4}")) {
            throw new IllegalArgumentException("El control anual necesita un año concreto.");
        }

        double horasPrevistasDiarias = obtenerHorasPrevistasDiarias(empleado);

        for (RegistroTurno turno : obtenerTurnos(empleado.getId(), anioFiltro)) {
            double horasOriginales = turno.calcularHorasOriginales();

            if (TIPO_NORMAL.equals(turno.getTipoDia()) && horasOriginales > 0) {
                resumen.horasTotalesTrabajadas += horasOriginales;
                resumen.diasTrabajados++;

                // Criterio de RRHH: solo computan los excesos sobre la jornada diaria prevista.
                if (horasOriginales > horasPrevistasDiarias) {
                    resumen.horasIrregularesPos += (horasOriginales - horasPrevistasDiarias);
                }
            }

            resumen.horasComplementarias += turno.getHorasComplementarias();

            LocalDate fecha = turno.getFecha();
            if (fecha != null
                    && fecha.getDayOfWeek() == DayOfWeek.SATURDAY
                    && !TIPO_VACACIONES.equals(turno.getTipoDia())
                    && (TIPO_LIBRE.equals(turno.getTipoDia()) || turno.getHoraEntrada() == null)) {
                resumen.sabadosLibres++;
            }

            if (TIPO_NORMAL.equals(turno.getTipoDia()) && turno.getHoraEntrada() != null && fecha != null) {
                boolean esDomingo = fecha.getDayOfWeek() == DayOfWeek.SUNDAY;
                if (esDomingo || GestorFestivos.esFestivo(fecha)) {
                    resumen.festivosTrabajados++;
                }
            }

            if (TIPO_VACACIONES.equals(turno.getTipoDia())) {
                resumen.diasVacaciones++;
            }
        }

        // Según criterio interno, se evalúa el porcentaje de irregulares positivas sobre el contrato anual.
        if (empleado.getHorasAnuales() > 0) {
            resumen.porcentajeIrregulares = (resumen.horasIrregularesPos / empleado.getHorasAnuales()) * 100.0;
        }

        return resumen;
    }

    /**
     * Calcula las horas complementarias del ciclo de nómina que contiene la
     * fecha de referencia (del día 13 al día 12 del mes siguiente).
     *
     * @param empleadoId identificador del empleado.
     * @param fechaReferencia fecha dentro del periodo de nómina deseado.
     * @return resumen con fechas de inicio/fin y total de horas
     * complementarias.
     * @throws IllegalArgumentException si {@code empleadoId} no es válido.
     * @throws NullPointerException si {@code fechaReferencia} es {@code null}.
     */
    public static ResumenNomina calcularResumenNomina(int empleadoId, LocalDate fechaReferencia) {
        if (empleadoId <= 0) {
            throw new IllegalArgumentException("El identificador del empleado no es válido.");
        }
        Objects.requireNonNull(fechaReferencia, "La fecha de referencia no puede ser null.");

        LocalDate inicio;
        LocalDate fin;
        if (fechaReferencia.getDayOfMonth() <= DIA_FIN_NOMINA) {
            inicio = fechaReferencia.minusMonths(1).withDayOfMonth(DIA_INICIO_NOMINA);
            fin = fechaReferencia.withDayOfMonth(DIA_FIN_NOMINA);
        } else {
            inicio = fechaReferencia.withDayOfMonth(DIA_INICIO_NOMINA);
            fin = fechaReferencia.plusMonths(1).withDayOfMonth(DIA_FIN_NOMINA);
        }

        return consultarResumenNomina(empleadoId, inicio, fin);
    }

    /**
     * Calcula las horas complementarias de nómina para el filtro seleccionado:
     * mes concreto (del 13 del mes anterior al 12 del mes elegido), año
     * completo (del 13 de diciembre anterior al 12 de diciembre del año
     * elegido) o todos los registros disponibles.
     *
     * @param empleadoId identificador del empleado.
     * @param anioFiltro año en formato {@code yyyy} o {@code "Todos"}.
     * @param mesFiltro {@code 0} para todo el año, o de {@code 1} a {@code 12}
     * para un mes concreto.
     * @return resumen de nómina del periodo calculado.
     * @throws IllegalArgumentException si el empleado, año o mes no son
     * válidos.
     */
    public static ResumenNomina calcularResumenNomina(int empleadoId, String anioFiltro, int mesFiltro) {
        if (empleadoId <= 0) {
            throw new IllegalArgumentException("El identificador del empleado no es válido.");
        }
        if (mesFiltro < 0 || mesFiltro > 12) {
            throw new IllegalArgumentException("El mes debe estar entre 0 y 12.");
        }

        boolean todosLosAnios = FILTRO_TODOS.equals(anioFiltro);
        LocalDate inicio = null;
        LocalDate fin = null;

        if (!todosLosAnios) {
            if (anioFiltro == null || !anioFiltro.matches("[0-9]{4}")) {
                throw new IllegalArgumentException("Selecciona un año válido.");
            }

            int anio = Integer.parseInt(anioFiltro);
            if (mesFiltro == 0) {
                inicio = LocalDate.of(anio - 1, 12, DIA_INICIO_NOMINA);
                fin = LocalDate.of(anio, 12, DIA_FIN_NOMINA);
            } else {
                YearMonth periodo = YearMonth.of(anio, mesFiltro);
                inicio = periodo.minusMonths(1).atDay(DIA_INICIO_NOMINA);
                fin = periodo.atDay(DIA_FIN_NOMINA);
            }
        }

        return consultarResumenNomina(empleadoId, inicio, fin);
    }

    // -------------------------------------------------------------------------
    // Métodos privados auxiliares
    // -------------------------------------------------------------------------
    private static ResumenNomina consultarResumenNomina(int empleadoId, LocalDate inicio, LocalDate fin) {
        boolean filtrarFechas = inicio != null && fin != null;
        String sql = "SELECT COALESCE(SUM(horas_complementarias), 0) AS total "
                + "FROM registro_horas WHERE empleado_id = ?";
        if (filtrarFechas) {
            sql += " AND fecha >= ? AND fecha <= ?";
        }

        try (Connection conn = conectar()) {
            if (conn == null) {
                throw new SQLException("No se ha podido conectar con la base de datos.");
            }
            try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
                pstmt.setInt(1, empleadoId);
                if (filtrarFechas) {
                    pstmt.setString(2, inicio.toString());
                    pstmt.setString(3, fin.toString());
                }
                try (ResultSet rs = pstmt.executeQuery()) {
                    if (!rs.next()) {
                        throw new SQLException("No se ha obtenido el resumen de nómina.");
                    }
                    return new ResumenNomina(inicio, fin, rs.getDouble("total"));
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("No se han podido calcular las complementarias de nómina.", e);
        }
    }

    private static double obtenerHorasPrevistasDiarias(Trabajador empleado) {
        double jornadaSemanal = empleado.getJornadaSemanal();
        if (jornadaSemanal == 12.0 || jornadaSemanal == 30.0) {
            return 6.0;
        }
        if (jornadaSemanal == 20.0 || jornadaSemanal == 25.0) {
            return 5.0;
        }
        return 8.0;
    }

    private static LocalTime parseHora(String texto) {
        if (texto == null || texto.isEmpty() || "null".equals(texto)) {
            return null;
        }
        return LocalTime.parse(texto);
    }

    private static RegistroTurno mapearTurno(ResultSet rs) throws SQLException {
        RegistroTurno turno = new RegistroTurno();
        turno.setEmpleadoId(rs.getInt("empleado_id"));
        String fechaStr = rs.getString("fecha");
        if (fechaStr != null) {
            turno.setFecha(LocalDate.parse(fechaStr));
        }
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

    // -------------------------------------------------------------------------
    // Clases de resumen
    // -------------------------------------------------------------------------
    /**
     * Contiene los indicadores anuales de jornada calculados para un
     * trabajador.
     */
    public static class ResumenJornada {

        /**
         * Total de horas planificadas acumuladas en el año.
         */
        public double horasTotalesTrabajadas = 0.0;
        /**
         * Número de días normales con turno planificado.
         */
        public int diasTrabajados = 0;
        /**
         * Suma de horas irregulares positivas acumuladas.
         */
        public double horasIrregularesPos = 0.0;
        /**
         * Porcentaje que representan las irregulares positivas sobre el
         * contrato anual.
         */
        public double porcentajeIrregulares = 0.0;
        /**
         * Total de horas complementarias registradas en el año.
         */
        public double horasComplementarias = 0.0;
        /**
         * Número de sábados libres (excluyendo vacaciones).
         */
        public int sabadosLibres = 0;
        /**
         * Número de domingos y festivos trabajados.
         */
        public int festivosTrabajados = 0;
        /**
         * Número de días de vacaciones registrados.
         */
        public int diasVacaciones = 0;
    }

    /**
     * Contiene los indicadores calculados para el periodo filtrado actualmente
     * en la interfaz principal.
     */
    public static class ResumenPeriodo {

        /**
         * Total de horas planificadas en el periodo.
         */
        public double horasPlanificadas = 0.0;
        /**
         * Total de horas efectivas trabajadas en el periodo.
         */
        public double horasEfectivas = 0.0;
        /**
         * Número de días con horas efectivas trabajadas.
         */
        public int diasTrabajados = 0;
        /**
         * Suma de horas irregulares positivas del periodo.
         */
        public double horasIrregularesPos = 0.0;
        /**
         * Número de sábados libres en el periodo.
         */
        public int sabadosLibres = 0;
        /**
         * Número de domingos y festivos trabajados en el periodo.
         */
        public int festivosTrabajados = 0;
        /**
         * Número de días de vacaciones en el periodo.
         */
        public int diasVacaciones = 0;
        /**
         * Acumulador de horas complementarias del periodo natural (no ciclo de
         * nómina).
         */
        public double horasComplementarias = 0.0;
    }

    /**
     * Resultado del cálculo de horas complementarias para un intervalo de
     * nómina.
     */
    public static class ResumenNomina {

        /**
         * Fecha de inicio del intervalo de nómina (incluida), o {@code null} si
         * incluye todos los registros.
         */
        public final LocalDate inicio;
        /**
         * Fecha de fin del intervalo de nómina (incluida), o {@code null} si
         * incluye todos los registros.
         */
        public final LocalDate fin;
        /**
         * Total de horas complementarias contabilizadas en el intervalo.
         */
        public final double horasComplementarias;

        /**
         * Crea una instancia de resumen de nómina.
         *
         * @param inicio fecha inicial del periodo, o {@code null} si no hay
         * acotación.
         * @param fin fecha final del periodo, o {@code null} si no hay
         * acotación.
         * @param horasComplementarias total de horas complementarias sumadas.
         */
        public ResumenNomina(LocalDate inicio, LocalDate fin, double horasComplementarias) {
            this.inicio = inicio;
            this.fin = fin;
            this.horasComplementarias = horasComplementarias;
        }
    }
}
