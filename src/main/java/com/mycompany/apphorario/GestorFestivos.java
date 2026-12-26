package com.mycompany.apphorario;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gestiona el calendario local de días festivos persistido en {@code festivos.txt}.
 *
 * <p>Sus métodos son sincronizados sobre la clase para coordinarse de forma
 * segura con la creación y restauración de copias de seguridad.</p>
 */
public final class GestorFestivos {

    private static final File ARCHIVO_FESTIVOS = new File("festivos.txt");
    private static Map<LocalDate, String> festivos = new HashMap<>();

    private GestorFestivos() {
    }

    /**
     * Lee el archivo {@code festivos.txt} línea por línea y carga en memoria
     * las fechas válidas en formato {@code YYYY-MM-DD = Nombre del festivo}.
     */
    public static synchronized void cargarFestivos() {
        festivos.clear();

        if (!ARCHIVO_FESTIVOS.exists()) {
            return;
        }

        try (BufferedReader br = new BufferedReader(new FileReader(ARCHIVO_FESTIVOS))) {
            String linea;
            while ((linea = br.readLine()) != null) {
                linea = linea.trim();
                if (linea.isEmpty() || linea.startsWith("#")) {
                    continue;
                }

                String[] partes = linea.split("=", 2);
                if (partes.length == 2) {
                    try {
                        LocalDate fecha = LocalDate.parse(partes[0].trim());
                        festivos.put(fecha, partes[1].trim());
                    } catch (Exception e) {
                        System.err.println("Error de formato en la fecha: " + partes[0]
                                + ". Debe ser AÑO-MES-DIA.");
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("Error al intentar leer el archivo de festivos: " + e.getMessage());
        }
    }

    /**
     * Comprueba si una fecha concreta está registrada como festivo.
     *
     * @param fecha fecha a comprobar.
     * @return {@code true} si la fecha figura en el calendario de festivos.
     */
    public static synchronized boolean esFestivo(LocalDate fecha) {
        return festivos.containsKey(fecha);
    }

    /**
     * Devuelve el nombre del festivo asociado a una fecha.
     *
     * @param fecha fecha a consultar.
     * @return nombre del festivo, o {@code null} si la fecha no es festiva.
     */
    public static synchronized String getNombreFestivo(LocalDate fecha) {
        return festivos.get(fecha);
    }

    /**
     * Sustituye los festivos en memoria y los escribe ordenados cronológicamente
     * en el archivo {@code festivos.txt}.
     *
     * @param nuevosFestivos mapa con las fechas y nombres de festivos a guardar.
     */
    public static synchronized void guardarFestivos(Map<LocalDate, String> nuevosFestivos) {
        festivos = new HashMap<>(nuevosFestivos);

        try (PrintWriter pw = new PrintWriter(new FileWriter(ARCHIVO_FESTIVOS))) {
            pw.println("# Archivo de Festivos");
            pw.println("# Formato: YYYY-MM-DD = Nombre del festivo");
            pw.println();

            List<LocalDate> fechasOrdenadas = new ArrayList<>(festivos.keySet());
            Collections.sort(fechasOrdenadas);

            for (LocalDate fecha : fechasOrdenadas) {
                pw.println(fecha + " = " + festivos.get(fecha));
            }
        } catch (IOException e) {
            System.err.println("Error al guardar el archivo de festivos: " + e.getMessage());
        }
    }

    /**
     * Devuelve una copia del mapa de festivos actualmente cargados en memoria.
     *
     * @return copia del mapa de festivos.
     */
    public static synchronized Map<LocalDate, String> getTodosLosFestivos() {
        return new HashMap<>(festivos);
    }

    /**
     * Recarga el archivo de festivos únicamente si la ruta restaurada coincide
     * con el archivo activo de la aplicación.
     *
     * @param ruta ruta del archivo de festivos modificado durante una restauración.
     */
    static synchronized void recargarSiCorresponde(Path ruta) {
        if (ARCHIVO_FESTIVOS.toPath().toAbsolutePath().normalize()
                .equals(ruta.toAbsolutePath().normalize())) {
            cargarFestivos();
        }
    }
}