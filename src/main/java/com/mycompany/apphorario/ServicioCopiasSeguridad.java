/*
 * Click nbfs://nbhost/SystemFileSystem/Templates/Licenses/license-default.txt to change this license
 * Click nbfs://nbhost/SystemFileSystem/Templates/Classes/Class.java to edit this template
 */
package com.mycompany.apphorario;

/**
 *
 * @author pablo
 */

import java.nio.file.Path;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

import java.util.OptionalInt;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.time.LocalDateTime;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;

import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.Properties;


/**
 * Servicio de copias de seguridad independiente
 * de la interfaz gráfica.
 */
public class ServicioCopiasSeguridad {

    // Configuración común a todas las copias.
    // 1. Constantes de configuración
    private static final DateTimeFormatter FORMATO_FECHA
            = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss");

    private static final int VERSION_FORMATO = 1;

    private static final String VERSION_APLICACION = "1.4-SNAPSHOT";

    private static final String NOMBRE_BD = "primark_horarios.db";

    private static final String NOMBRE_FESTIVOS = "festivos.txt";

    private static final String NOMBRE_METADATA = "metadata.properties";

    // 2. Enumeración
    /**
     * Motivo de la copia y número de copias recientes que se conservarán por
     * tipo.
     */
    public enum TipoCopia {

        MANUAL,
        AUTOMATICA(30),
        PRE_IMPORTACION(20),
        PRE_RESTAURACION(5);

        // Atributo de la enumeración
        private final OptionalInt limiteConservacion;

        // Constructores de la enumeración
        // Sin límite: la limpieza automática debe omitir este tipo.
        TipoCopia() {
            this.limiteConservacion = OptionalInt.empty();
        }

        // Métodos de la enumeración
        TipoCopia(int limite) {
            if (limite <= 0) {
                throw new IllegalArgumentException(
                        "El límite debe ser positivo."
                );
            }

            this.limiteConservacion = OptionalInt.of(limite);
        }

        /**
         * Devuelve el límite de copias, o un valor vacío si no hay límite.
         */
        public OptionalInt getLimiteConservacion() {
            return limiteConservacion;
        }
    }

    // 3. Atributos de instancia
    // Rutas propias de cada instancia del servicio.
    private final Path rutaBaseDatos;
    private final Path rutaFestivos;
    private final Path directorioCopias;

    /**
     * Configura las rutas sin abrir la base de datos
     * ni crear archivos.
     *
     * @param rutaBaseDatos archivo de la base de datos SQLite
     * @param rutaFestivos archivo de festivos, aunque todavía no exista
     * @param directorioCopias carpeta de destino predeterminada
     * @throws NullPointerException si alguna de las rutas es nula
     */
    
    // 4. Constructor del servicio
    public ServicioCopiasSeguridad(Path rutaBaseDatos,
                                   Path rutaFestivos,
                                   Path directorioCopias) {

        this.rutaBaseDatos = Objects.requireNonNull(
                rutaBaseDatos, "Falta la ruta de la base de datos.");

        this.rutaFestivos = Objects.requireNonNull(
                rutaFestivos, "Falta la ruta del archivo de festivos.");

        this.directorioCopias = Objects.requireNonNull(
                directorioCopias, "Falta el directorio de copias.");
    }

    /**
     * Crea el directorio de copias y los directorios superiores que falten.
     *
     * @throws IOException si la ruta está ocupada por un archivo o no se puede
     * crear
     */
    private void crearDirectorioSiNoExiste() throws IOException {
        Files.createDirectories(directorioCopias);
    }

    /**
     * Propone un nombre para el directorio de copias sin crear ni reservar el
     * ZIP. Al guardar se deberá crear el archivo sin reemplazar uno existente.
     *
     * @param tipo motivo de la copia
     * @return nombre del ZIP, con un sufijo numérico si ya está ocupado
     */
    private String generarNombreCopia(TipoCopia tipo) {

        Objects.requireNonNull(tipo, "Falta el tipo de copia.");

        String fecha = LocalDateTime.now().format(FORMATO_FECHA);

        String base = "horarios_" + tipo.name() + "_" + fecha;

        String nombre = base + ".zip";

        int sufijo = 1;

        while (Files.exists(directorioCopias.resolve(nombre),
                LinkOption.NOFOLLOW_LINKS)) {

            nombre = base + "_" + sufijo + ".zip";
            sufijo++;
        }

        return nombre;
    }

    /**
     * Genera una instantánea SQLite en la carpeta temporal de esta operación.
     *
     * El llamador se encarga de eliminarla después de validar y comprimir la
     * copia.
     *
     * @param directorioTemporal carpeta de trabajo existente y exclusiva de
     * esta copia
     * @return ruta de la base copiada, todavía pendiente de validación
     * @throws IOException si el origen no es válido o no se puede reservar el
     * destino
     * @throws SQLException si SQLite no puede abrir el origen o generar la
     * copia
     */
    private Path crearCopiaSQLite(Path directorioTemporal)
            throws IOException, SQLException {

        Objects.requireNonNull(
                directorioTemporal,
                "Falta el directorio temporal."
        );

        if (!Files.isRegularFile(rutaBaseDatos)
                || Files.size(rutaBaseDatos) == 0) {

            throw new IOException(
                    "La base de datos no existe, no es un archivo o está vacía: "
                    + rutaBaseDatos
            );
        }

        // Abrir solo para lectura, sin crear una base nueva
        // si el origen desaparece.
        String url = "jdbc:sqlite:"
                + rutaBaseDatos.toUri().toASCIIString()
                + "?mode=ro";

        Path destino = directorioTemporal.resolve(
                "primark_horarios.db"
        );

        // Reservar un archivo vacío.
        // Si ya existe, fallar antes de entrar en el try.
        Files.createFile(destino);

        try (Connection conexion = DriverManager.getConnection(url); PreparedStatement sentencia
                = conexion.prepareStatement("VACUUM INTO ?")) {

            sentencia.setString(
                    1,
                    destino.toAbsolutePath().toString()
            );

            sentencia.execute();

        } catch (SQLException | RuntimeException error) {

            try {
                Files.deleteIfExists(destino);

            } catch (IOException errorLimpieza) {
                error.addSuppressed(errorLimpieza);
            }

            throw error;
        }

        return destino;
    }

    /**
     * Comprueba el archivo, la integridad de SQLite y el esquema mínimo de
     * horarios.
     */
    private void validarBaseDatos(Path archivoBD)
            throws IOException, SQLException {

        Objects.requireNonNull(
                archivoBD,
                "Falta la ruta de la copia."
        );

        if (!Files.isRegularFile(archivoBD)
                || !Files.isReadable(archivoBD)
                || Files.size(archivoBD) == 0) {

            throw new IOException(
                    "Copia inexistente, ilegible o vacía: "
                    + archivoBD
            );
        }

        String url = "jdbc:sqlite:"
                + archivoBD.toUri().toASCIIString()
                + "?mode=ro";

        try (Connection conexion = DriverManager.getConnection(url)) {

            validarIntegridad(conexion);

            validarTabla(
                    conexion,
                    "empleado",
                    true,
                    List.of("id"),
                    "nombre",
                    "apellidos",
                    "jornada_semanal",
                    "horas_anuales"
            );

            validarTabla(
                    conexion,
                    "registro_horas",
                    true,
                    List.of("empleado_id", "fecha"),
                    "dia_semana",
                    "hora_entrada",
                    "hora_salida",
                    "minutos_descanso",
                    "horas_complementarias",
                    "tipo_dia",
                    "observaciones",
                    "hora_entrada_real",
                    "hora_salida_real"
            );

            // Las copias anteriores a la importación por correo
            // pueden no tener esta tabla.
            validarTabla(
                    conexion,
                    "importacion_correo",
                    false,
                    List.of("id_adjunto"),
                    "asunto",
                    "fecha_correo",
                    "nombre_original",
                    "ruta_archivo",
                    "hash_sha256",
                    "estado",
                    "turnos_importados",
                    "mensaje_error",
                    "fecha_proceso"
            );
        }
    }

    /**
     * SQLite debe devolver una única fila con el texto "ok".
     */
    private void validarIntegridad(Connection conexion)
            throws SQLException {

        try (Statement consulta = conexion.createStatement(); ResultSet filas = consulta.executeQuery(
                "PRAGMA integrity_check"
        )) {

            if (!filas.next()) {
                throw new SQLException(
                        "SQLite no devolvió el resultado de integridad."
                );
            }

            String resultado = filas.getString(1);

            if (!"ok".equalsIgnoreCase(resultado) || filas.next()) {

                throw new SQLException(
                        "Error de integridad en la copia: "
                        + resultado
                );
            }
        }
    }

    /**
     * La clave incluye sus propias columnas. Se permiten columnas adicionales.
     */
    private void validarTabla(
            Connection conexion,
            String tabla,
            boolean obligatoria,
            List<String> clave,
            String... columnas) throws SQLException {

        String sql = "SELECT type FROM pragma_table_list "
                + "WHERE schema = 'main' "
                + "AND name = ? COLLATE NOCASE";

        try (PreparedStatement consulta
                = conexion.prepareStatement(sql)) {

            consulta.setString(1, tabla);

            try (ResultSet filas = consulta.executeQuery()) {

                if (!filas.next()) {

                    if (obligatoria) {
                        throw new SQLException(
                                "Falta la tabla obligatoria: " + tabla
                        );
                    }

                    return;
                }

                if (!"table".equals(filas.getString("type"))) {

                    throw new SQLException(
                            "Se esperaba una tabla ordinaria: " + tabla
                    );
                }
            }
        }

        Set<String> faltantes = new HashSet<>(List.of(columnas));

        faltantes.addAll(clave);

        int partesClave = 0;

        String info = "SELECT name, pk "
                + "FROM pragma_table_info(?, 'main')";

        try (PreparedStatement consulta
                = conexion.prepareStatement(info)) {

            consulta.setString(1, tabla);

            try (ResultSet filas = consulta.executeQuery()) {

                while (filas.next()) {

                    String nombre = filas.getString("name")
                            .toLowerCase(Locale.ROOT);

                    faltantes.remove(nombre);

                    int posicion = filas.getInt("pk");

                    if (posicion > 0) {

                        partesClave++;

                        if (posicion > clave.size()
                                || !clave.get(posicion - 1).equals(nombre)) {

                            throw new SQLException(
                                    "Clave primaria incompatible en "
                                    + tabla
                            );
                        }
                    }
                }
            }
        }

        if (!faltantes.isEmpty()) {

            throw new SQLException(
                    "Faltan columnas en " + tabla + ": " + faltantes
            );
        }

        if (partesClave != clave.size()) {

            throw new SQLException(
                    "Clave primaria incompleta en " + tabla
            );
        }
    }


    
    
}
