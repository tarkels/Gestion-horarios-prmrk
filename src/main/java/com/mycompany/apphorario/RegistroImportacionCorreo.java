package com.mycompany.apphorario;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

/**
 * Gestiona el historial en SQLite de los archivos PDF recibidos por correo.
 *
 * <p>
 * Cada adjunto se identifica de forma única por cuenta, carpeta,
 * {@code UIDVALIDITY}, {@code UID} del mensaje y posición del adjunto. Esto
 * permite distinguir qué archivos se importaron correctamente, cuáles fallaron
 * (para reintentarlos) y cuáles son copias de un PDF ya procesado.</p>
 */
public final class RegistroImportacionCorreo {

    private static final String FORMATO_FECHA_CORREO = "yyyy-MM-dd HH:mm:ss";

    private static final String SQL_CREAR_TABLA
            = "CREATE TABLE IF NOT EXISTS importacion_correo ("
            + "id_adjunto TEXT PRIMARY KEY, "
            + "asunto TEXT, "
            + "fecha_correo TEXT, "
            + "nombre_original TEXT, "
            + "ruta_archivo TEXT, "
            + "hash_sha256 TEXT, "
            + "estado TEXT NOT NULL, "
            + "turnos_importados INTEGER NOT NULL DEFAULT 0, "
            + "mensaje_error TEXT, "
            + "fecha_proceso TEXT NOT NULL"
            + ")";

    private static final String SQL_IDS_FINALIZADOS
            = "SELECT id_adjunto FROM importacion_correo WHERE estado IN (?, ?)";

    private static final String SQL_CONTENIDO_YA_IMPORTADO
            = "SELECT 1 FROM importacion_correo "
            + "WHERE hash_sha256 = ? AND estado = ? AND id_adjunto <> ? LIMIT 1";

    private static final String SQL_REGISTRAR
            = "INSERT INTO importacion_correo ("
            + "id_adjunto, asunto, fecha_correo, nombre_original, ruta_archivo, "
            + "hash_sha256, estado, turnos_importados, mensaje_error, fecha_proceso) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
            + "ON CONFLICT(id_adjunto) DO UPDATE SET "
            + "ruta_archivo = excluded.ruta_archivo, "
            + "hash_sha256 = excluded.hash_sha256, "
            + "estado = excluded.estado, "
            + "turnos_importados = excluded.turnos_importados, "
            + "mensaje_error = excluded.mensaje_error, "
            + "fecha_proceso = excluded.fecha_proceso";

    /**
     * Estados posibles del procesamiento de un adjunto de correo.
     */
    public enum Estado {
        /**
         * Los turnos del PDF se han importado y guardado correctamente.
         */
        IMPORTADO,
        /**
         * El contenido coincide con otro PDF ya importado y no se vuelve a
         * procesar.
         */
        DUPLICADO,
        /**
         * Ocurrió un error al leer o guardar el PDF; se reintentará en la
         * próxima sincronización.
         */
        ERROR
    }

    private RegistroImportacionCorreo() {
    }

    /**
     * Crea la tabla {@code importacion_correo} en la base de datos si todavía
     * no existe.
     *
     * @throws SQLException si ocurre un error al abrir la base de datos o
     * ejecutar el DDL.
     */
    public static void inicializarTabla() throws SQLException {
        try (Connection conn = conectar(); Statement stmt = conn.createStatement()) {
            stmt.execute(SQL_CREAR_TABLA);
        }
    }

    /**
     * Obtiene los identificadores de adjuntos que ya no deben descargarse de
     * nuevo (estados {@link Estado#IMPORTADO} y {@link Estado#DUPLICADO}). Los
     * adjuntos en estado {@link Estado#ERROR} se omiten para permitir su
     * reintento.
     *
     * @return conjunto de identificadores de adjuntos finalizados.
     * @throws SQLException si ocurre un error al consultar la base de datos.
     */
    public static Set<String> idsFinalizados() throws SQLException {
        Set<String> ids = new HashSet<>();
        try (Connection conn = conectar(); PreparedStatement ps = conn.prepareStatement(SQL_IDS_FINALIZADOS)) {
            ps.setString(1, Estado.IMPORTADO.name());
            ps.setString(2, Estado.DUPLICADO.name());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getString(1));
                }
            }
        }
        return ids;
    }

    /**
     * Comprueba si ya existe otro adjunto importado con el mismo hash SHA-256.
     *
     * @param hashSha256 resumen SHA-256 del archivo descargado.
     * @param idAdjuntoActual identificador del adjunto que se está evaluando.
     * @return {@code true} si otro adjunto distinto ya fue importado con ese
     * mismo contenido.
     * @throws SQLException si ocurre un error al consultar la base de datos.
     */
    public static boolean contenidoYaImportado(String hashSha256, String idAdjuntoActual)
            throws SQLException {
        try (Connection conn = conectar(); PreparedStatement ps = conn.prepareStatement(SQL_CONTENIDO_YA_IMPORTADO)) {
            ps.setString(1, hashSha256);
            ps.setString(2, Estado.IMPORTADO.name());
            ps.setString(3, idAdjuntoActual);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * Inserta un registro de importación o actualiza su estado si el adjunto ya
     * existía.
     *
     * @param adjunto metadatos y ruta local del adjunto descargado.
     * @param estado resultado del procesamiento del adjunto.
     * @param turnos número de turnos importados desde el archivo.
     * @param mensajeError descripción del error si el estado es
     * {@link Estado#ERROR}, o {@code null}.
     * @throws SQLException si ocurre un error al guardar el registro en SQLite.
     */
    public static void registrar(GestorCorreoIMAP.AdjuntoDescargado adjunto,
            Estado estado, int turnos, String mensajeError) throws SQLException {
        String fechaCorreo = adjunto.getFechaCorreo() == null
                ? null
                : new SimpleDateFormat(FORMATO_FECHA_CORREO).format(adjunto.getFechaCorreo());

        try (Connection conn = conectar(); PreparedStatement ps = conn.prepareStatement(SQL_REGISTRAR)) {
            ps.setString(1, adjunto.getIdAdjunto());
            ps.setString(2, adjunto.getAsunto());
            ps.setString(3, fechaCorreo);
            ps.setString(4, adjunto.getNombreOriginal());
            ps.setString(5, adjunto.getArchivo().toString());
            ps.setString(6, adjunto.getHashSha256());
            ps.setString(7, estado.name());
            ps.setInt(8, turnos);
            ps.setString(9, mensajeError);
            ps.setString(10, LocalDateTime.now().withNano(0).toString());
            ps.executeUpdate();
        }
    }

    private static Connection conectar() throws SQLException {
        Connection conn = BaseDeDatos.conectar();
        if (conn == null) {
            throw new SQLException("No se pudo abrir la base de datos.");
        }
        return conn;
    }
}
