package com.mycompany.apphorario;

/**
 * Representa a un trabajador registrado en la aplicación y los parámetros
 * básicos de su contrato a jornada parcial.
 */
public class Trabajador {

    private int id;
    private String nombre;
    private String apellidos;
    private double jornadaSemanal;
    private double horasAnuales;

    /**
     * Crea una nueva instancia de trabajador con todos sus datos contractuales.
     *
     * @param id identificador único del trabajador en la base de datos.
     * @param nombre nombre del trabajador.
     * @param apellidos apellidos del trabajador.
     * @param jornadaSemanal horas contratadas por semana.
     * @param horasAnuales cómputo total de horas contratadas al año.
     */
    public Trabajador(int id, String nombre, String apellidos, double jornadaSemanal, double horasAnuales) {
        this.id = id;
        this.nombre = nombre;
        this.apellidos = apellidos;
        this.jornadaSemanal = jornadaSemanal;
        this.horasAnuales = horasAnuales;
    }

    /**
     * Devuelve el identificador único del trabajador.
     *
     * @return identificador en base de datos.
     */
    public int getId() {
        return id;
    }

    /**
     * Establece el identificador único del trabajador.
     *
     * @param id nuevo identificador en base de datos.
     */
    public void setId(int id) {
        this.id = id;
    }

    /**
     * Devuelve el nombre del trabajador.
     *
     * @return nombre del trabajador.
     */
    public String getNombre() {
        return nombre;
    }

    /**
     * Establece el nombre del trabajador.
     *
     * @param nombre nuevo nombre del trabajador.
     */
    public void setNombre(String nombre) {
        this.nombre = nombre;
    }

    /**
     * Devuelve los apellidos del trabajador.
     *
     * @return apellidos del trabajador.
     */
    public String getApellidos() {
        return apellidos;
    }

    /**
     * Establece los apellidos del trabajador.
     *
     * @param apellidos nuevos apellidos del trabajador.
     */
    public void setApellidos(String apellidos) {
        this.apellidos = apellidos;
    }

    /**
     * Devuelve la jornada semanal contratada en horas.
     *
     * @return horas semanales contratadas.
     */
    public double getJornadaSemanal() {
        return jornadaSemanal;
    }

    /**
     * Establece la jornada semanal contratada en horas.
     *
     * @param jornadaSemanal nuevas horas semanales contratadas.
     */
    public void setJornadaSemanal(double jornadaSemanal) {
        this.jornadaSemanal = jornadaSemanal;
    }

    /**
     * Devuelve el cómputo anual de horas contratadas.
     *
     * @return horas anuales contratadas.
     */
    public double getHorasAnuales() {
        return horasAnuales;
    }

    /**
     * Establece el cómputo anual de horas contratadas.
     *
     * @param horasAnuales nuevas horas anuales contratadas.
     */
    public void setHorasAnuales(double horasAnuales) {
        this.horasAnuales = horasAnuales;
    }
}
