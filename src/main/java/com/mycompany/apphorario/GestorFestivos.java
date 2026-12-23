/*
 * Click nbfs://nbhost/SystemFileSystem/Templates/Licenses/license-default.txt to change this license
 * Click nbfs://nbhost/SystemFileSystem/Templates/Classes/Class.java to edit this template
 */
package com.mycompany.apphorario;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

/**
 * Calendario local. Comparte el bloqueo de clase con la restauración de copias.
 * @author pablo
 */
public class GestorFestivos {

    // Añadimos 'static' para que pertenezcan a la clase a nivel global
    private static Map<LocalDate, String> festivos = new HashMap<>();
    
    // Suponemos que el archivo se llamará "festivos.txt" y estará junto al ejecutable
    private static File archivoFestivos = new File("festivos.txt");

    // Constructor privado para evitar que alguien haga un 'new GestorFestivos()' por error
    private GestorFestivos() {
    }

    /**
     * Lee el archivo de texto línea por línea y guarda las fechas en memoria.
     * Ahora es un método estático.
     */
    public static synchronized void cargarFestivos() {
        festivos.clear();
        
        if (!archivoFestivos.exists()) {
            System.out.println("Aviso: No se encontró el archivo " + archivoFestivos.getName() + ". Por favor, créalo junto al ejecutable.");
            return;
        }

        try (BufferedReader br = new BufferedReader(new FileReader(archivoFestivos))) {
            String linea;
            while ((linea = br.readLine()) != null) {
                linea = linea.trim();
                
                // Ignorar comentarios (líneas que empiezan por #) y líneas vacías
                if (linea.isEmpty() || linea.startsWith("#")) {
                    continue;
                }

                // Separar la fecha del nombre del festivo usando el '='
                String[] partes = linea.split("=");
                if (partes.length == 2) {
                    try {
                        LocalDate fecha = LocalDate.parse(partes[0].trim());
                        String nombreFestivo = partes[1].trim();
                        festivos.put(fecha, nombreFestivo);
                    } catch (Exception e) {
                        System.err.println("Error de formato en la fecha: " + partes[0] + ". Debe ser AÑO-MES-DIA.");
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("Error al intentar leer el archivo de festivos: " + e.getMessage());
        }
    }

    /**
     * Comprueba rápidamente si una fecha concreta está en nuestra lista de festivos.
     */
    public static synchronized boolean esFestivo(LocalDate fecha) {
        return festivos.containsKey(fecha);
    }

    /**
     * Devuelve el nombre del festivo (ej: "Día del Trabajador") o null si no lo es.
     */
    public static synchronized String getNombreFestivo(LocalDate fecha) {
        return festivos.get(fecha);
    }
    
    /**
     * Escribe la lista de festivos (fecha y nombre) desde la interfaz gráfica al archivo de texto.
     */
    public static synchronized void guardarFestivos(Map<LocalDate, String> nuevosFestivos) {
        festivos = new HashMap<>(nuevosFestivos); // Actualizamos la memoria
        
        try (java.io.PrintWriter pw = new java.io.PrintWriter(new java.io.FileWriter(archivoFestivos))) {
            pw.println("# Archivo de Festivos");
            pw.println("# Formato: YYYY-MM-DD = Nombre del festivo");
            pw.println("");
            
            // Ordenamos las fechas cronológicamente para que el archivo quede limpio
            java.util.List<LocalDate> fechasOrdenadas = new java.util.ArrayList<>(festivos.keySet());
            java.util.Collections.sort(fechasOrdenadas);
            
            for (LocalDate fecha : fechasOrdenadas) {
                pw.println(fecha.toString() + " = " + festivos.get(fecha));
            }
        } catch (IOException e) {
            System.err.println("Error al guardar el archivo de festivos: " + e.getMessage());
        }
    }
    
    /**
     * Método auxiliar para devolver todos los festivos cargados en memoria.
     */
    public static synchronized Map<LocalDate, String> getTodosLosFestivos() {
        return new HashMap<>(festivos);
    }

    /** No mezclar una restauración de ensayo con el calendario de la aplicación. */
    static synchronized void recargarSiCorresponde(java.nio.file.Path ruta) {
        if (archivoFestivos.toPath().toAbsolutePath().normalize()
                .equals(ruta.toAbsolutePath().normalize())) {
            cargarFestivos();
        }
    }
    
    
}
