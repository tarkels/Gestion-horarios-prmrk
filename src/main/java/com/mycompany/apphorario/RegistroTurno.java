package com.mycompany.apphorario;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Duration;

/**
 * Representa un registro diario de turno de trabajo, incluyendo tanto el
 * horario planificado originalmente como las posibles modificaciones reales,
 * descansos, horas complementarias y observaciones.
 */
public class RegistroTurno {

    private static final long MINUTOS_DIA = 1440L;
    private static final long UMBRAL_DESCANSO_MINUTOS = 360L;
    private static final int DESCANSO_ESTANDAR_MINUTOS = 30;

    private int id;
    private int empleadoId;
    private LocalDate fecha;
    private String diaSemana;
    private LocalTime horaEntrada;
    private LocalTime horaSalida;
    private LocalTime horaEntradaReal;
    private LocalTime horaSalidaReal;
    private int minutosDescanso;
    private double horasComplementarias;
    private String tipoDia;
    private String observaciones;

    /**
     * Crea un registro de turno vacío para su inicialización mediante setters.
     */
    public RegistroTurno() {
    }

    /**
     * Crea un registro de turno con los datos planificados e inicializa el
     * descanso estándar de 30 minutos si la jornada bruta supera las 6 horas.
     *
     * @param id identificador del registro en base de datos.
     * @param empleadoId identificador del trabajador asociado.
     * @param fecha fecha del turno.
     * @param diaSemana nombre del día de la semana.
     * @param horaEntrada hora de entrada planificada.
     * @param horaSalida hora de salida planificada.
     * @param horasComplementarias horas complementarias registradas.
     * @param tipoDia tipo de día (por ejemplo, {@code NORMAL}, {@code LIBRE} o
     * {@code VACACIONES}).
     * @param observaciones notas u observaciones adicionales del día.
     */
    public RegistroTurno(int id, int empleadoId, LocalDate fecha, String diaSemana,
            LocalTime horaEntrada, LocalTime horaSalida, double horasComplementarias,
            String tipoDia, String observaciones) {
        this.id = id;
        this.empleadoId = empleadoId;
        this.fecha = fecha;
        this.diaSemana = diaSemana;
        this.horaEntrada = horaEntrada;
        this.horaSalida = horaSalida;
        this.horasComplementarias = horasComplementarias;
        this.tipoDia = tipoDia;
        this.observaciones = observaciones;

        if (horaEntrada != null && horaSalida != null) {
            long minutosTotales = minutosEntre(horaEntrada, horaSalida);
            this.minutosDescanso = (minutosTotales > UMBRAL_DESCANSO_MINUTOS)
                    ? DESCANSO_ESTANDAR_MINUTOS
                    : 0;
        } else {
            this.minutosDescanso = 0;
        }
    }

    /**
     * Devuelve la hora de entrada efectiva del turno: la real si se ha
     * modificado, o la planificada en caso contrario.
     *
     * @return hora de entrada efectiva, o {@code null} si no existe horario.
     */
    public LocalTime getEntradaEfectiva() {
        return (horaEntradaReal != null) ? horaEntradaReal : horaEntrada;
    }

    /**
     * Devuelve la hora de salida efectiva del turno: la real si se ha
     * modificado, o la planificada en caso contrario.
     *
     * @return hora de salida efectiva, o {@code null} si no existe horario.
     */
    public LocalTime getSalidaEfectiva() {
        return (horaSalidaReal != null) ? horaSalidaReal : horaSalida;
    }

    /**
     * Calcula los minutos de descanso aplicables al horario efectivo trabajado.
     * Si la jornada efectiva supera las 6 horas, garantiza al menos 30 minutos.
     *
     * @return minutos de descanso efectivos.
     */
    public int calcularDescansoEfectivo() {
        LocalTime entrada = getEntradaEfectiva();
        LocalTime salida = getSalidaEfectiva();
        if (entrada == null || salida == null) {
            return 0;
        }
        long minutos = minutosEntre(entrada, salida);
        return (minutos > UMBRAL_DESCANSO_MINUTOS)
                ? Math.max(DESCANSO_ESTANDAR_MINUTOS, minutosDescanso)
                : minutosDescanso;
    }

    /**
     * Calcula el total de horas netas trabajadas según el horario efectivo,
     * descontando el descanso correspondiente.
     *
     * @return horas efectivas trabajadas.
     */
    public double calcularHorasEfectivas() {
        LocalTime entrada = getEntradaEfectiva();
        LocalTime salida = getSalidaEfectiva();
        if (entrada == null || salida == null) {
            return 0.0;
        }
        long minutos = minutosEntre(entrada, salida);
        return Math.max(0.0, (minutos - calcularDescansoEfectivo()) / 60.0);
    }

    /**
     * Calcula el total de horas netas del turno planificado originalmente,
     * utilizado para el cómputo de contrato y saldo de horas irregulares.
     *
     * @return horas netas planificadas originalmente.
     */
    public double calcularHorasOriginales() {
        if (horaEntrada == null || horaSalida == null) {
            return 0.0;
        }
        long minutos = minutosEntre(horaEntrada, horaSalida);
        int descansoOriginal = (minutos > UMBRAL_DESCANSO_MINUTOS)
                ? DESCANSO_ESTANDAR_MINUTOS
                : 0;
        return Math.max(0.0, (minutos - descansoOriginal) / 60.0);
    }

    /**
     * Devuelve el identificador del registro.
     *
     * @return identificador en base de datos.
     */
    public int getId() {
        return id;
    }

    /**
     * Establece el identificador del registro.
     *
     * @param id nuevo identificador en base de datos.
     */
    public void setId(int id) {
        this.id = id;
    }

    /**
     * Devuelve el identificador del trabajador asociado al turno.
     *
     * @return identificador del empleado.
     */
    public int getEmpleadoId() {
        return empleadoId;
    }

    /**
     * Establece el identificador del trabajador asociado al turno.
     *
     * @param empleadoId identificador del empleado.
     */
    public void setEmpleadoId(int empleadoId) {
        this.empleadoId = empleadoId;
    }

    /**
     * Devuelve la fecha del turno.
     *
     * @return fecha del turno.
     */
    public LocalDate getFecha() {
        return fecha;
    }

    /**
     * Establece la fecha del turno.
     *
     * @param fecha nueva fecha del turno.
     */
    public void setFecha(LocalDate fecha) {
        this.fecha = fecha;
    }

    /**
     * Devuelve el nombre del día de la semana.
     *
     * @return día de la semana.
     */
    public String getDiaSemana() {
        return diaSemana;
    }

    /**
     * Establece el nombre del día de la semana.
     *
     * @param diaSemana nuevo día de la semana.
     */
    public void setDiaSemana(String diaSemana) {
        this.diaSemana = diaSemana;
    }

    /**
     * Devuelve la hora de entrada planificada.
     *
     * @return hora de entrada planificada.
     */
    public LocalTime getHoraEntrada() {
        return horaEntrada;
    }

    /**
     * Establece la hora de entrada planificada.
     *
     * @param horaEntrada nueva hora de entrada planificada.
     */
    public void setHoraEntrada(LocalTime horaEntrada) {
        this.horaEntrada = horaEntrada;
    }

    /**
     * Devuelve la hora de salida planificada.
     *
     * @return hora de salida planificada.
     */
    public LocalTime getHoraSalida() {
        return horaSalida;
    }

    /**
     * Establece la hora de salida planificada.
     *
     * @param horaSalida nueva hora de salida planificada.
     */
    public void setHoraSalida(LocalTime horaSalida) {
        this.horaSalida = horaSalida;
    }

    /**
     * Devuelve la hora de entrada real si el turno fue modificado.
     *
     * @return hora de entrada real, o {@code null} si coincide con la
     * planificada.
     */
    public LocalTime getHoraEntradaReal() {
        return horaEntradaReal;
    }

    /**
     * Establece la hora de entrada real del turno.
     *
     * @param horaEntradaReal nueva hora de entrada real.
     */
    public void setHoraEntradaReal(LocalTime horaEntradaReal) {
        this.horaEntradaReal = horaEntradaReal;
    }

    /**
     * Devuelve la hora de salida real si el turno fue modificado.
     *
     * @return hora de salida real, o {@code null} si coincide con la
     * planificada.
     */
    public LocalTime getHoraSalidaReal() {
        return horaSalidaReal;
    }

    /**
     * Establece la hora de salida real del turno.
     *
     * @param horaSalidaReal nueva hora de salida real.
     */
    public void setHoraSalidaReal(LocalTime horaSalidaReal) {
        this.horaSalidaReal = horaSalidaReal;
    }

    /**
     * Devuelve los minutos de descanso configurados para este turno.
     *
     * @return minutos de descanso.
     */
    public int getMinutosDescanso() {
        return minutosDescanso;
    }

    /**
     * Establece los minutos de descanso para este turno.
     *
     * @param minutosDescanso nuevos minutos de descanso.
     */
    public void setMinutosDescanso(int minutosDescanso) {
        this.minutosDescanso = minutosDescanso;
    }

    /**
     * Devuelve las horas complementarias registradas en el turno.
     *
     * @return horas complementarias.
     */
    public double getHorasComplementarias() {
        return horasComplementarias;
    }

    /**
     * Establece las horas complementarias registradas en el turno.
     *
     * @param horasComplementarias nuevas horas complementarias.
     */
    public void setHorasComplementarias(double horasComplementarias) {
        this.horasComplementarias = horasComplementarias;
    }

    /**
     * Devuelve el tipo de día del registro.
     *
     * @return tipo de día.
     */
    public String getTipoDia() {
        return tipoDia;
    }

    /**
     * Establece el tipo de día del registro.
     *
     * @param tipoDia nuevo tipo de día.
     */
    public void setTipoDia(String tipoDia) {
        this.tipoDia = tipoDia;
    }

    /**
     * Devuelve las observaciones asociadas al turno.
     *
     * @return observaciones del turno.
     */
    public String getObservaciones() {
        return observaciones;
    }

    /**
     * Establece las observaciones asociadas al turno.
     *
     * @param observaciones nuevas observaciones del turno.
     */
    public void setObservaciones(String observaciones) {
        this.observaciones = observaciones;
    }

    private long minutosEntre(LocalTime entrada, LocalTime salida) {
        long minutos = Duration.between(entrada, salida).toMinutes();
        if (minutos < 0) {
            // Ajuste para turnos que cruzan la medianoche.
            minutos += MINUTOS_DIA;
        }
        return minutos;
    }
}
