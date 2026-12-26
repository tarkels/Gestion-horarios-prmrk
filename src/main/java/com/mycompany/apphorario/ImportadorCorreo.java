package com.mycompany.apphorario;

import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import javax.mail.MessagingException;

/**
 * Orquesta el recorrido completo de importación de cuadrantes por correo:
 * descarga IMAP en la carpeta {@code Rotas}, detección de duplicados por hash,
 * lectura con {@link LectorPDF}, guardado en {@link BaseDeDatos} y registro en
 * {@link RegistroImportacionCorreo}.
 *
 * <p>No depende de Swing, por lo que puede ejecutarse en segundo plano.</p>
 */
public final class ImportadorCorreo {

    private ImportadorCorreo() {
    }

    /**
     * Ejecuta la sincronización de correos del remitente configurado e importa
     * los cuadrantes PDF nuevos para el trabajador indicado.
     *
     * @param empleado trabajador cuyos turnos se van a extraer de los PDF.
     * @param usuario dirección de correo de la cuenta IMAP.
     * @param password contraseña o contraseña de aplicación de la cuenta.
     * @param remitente dirección del remitente de los cuadrantes.
     * @return resumen con contadores de archivos, turnos, duplicados y errores.
     * @throws MessagingException si falla la autenticación o la comunicación IMAP.
     * @throws IOException si falla la escritura local de los adjuntos.
     * @throws SQLException si falla la lectura o escritura del historial en SQLite.
     */
    public static Resultado importar(Trabajador empleado, String usuario,
            char[] password, String remitente)
            throws MessagingException, IOException, SQLException {
        RegistroImportacionCorreo.inicializarTabla();

        // Cargamos el historial una sola vez antes de abrir la conexión IMAP.
        Set<String> yaProcesados = RegistroImportacionCorreo.idsFinalizados();

        GestorCorreoIMAP.ResultadoDescarga descarga = GestorCorreoIMAP.descargarCuadrantes(
                usuario,
                password,
                ConfiguracionCorreo.getHost(),
                ConfiguracionCorreo.getPuerto(),
                remitente,
                id -> !yaProcesados.contains(id));

        Resultado resultado = new Resultado();
        resultado.mensajesCoincidentes = descarga.getMensajesCoincidentes();
        resultado.errores.addAll(descarga.getErrores());

        for (GestorCorreoIMAP.AdjuntoDescargado adjunto : descarga.getAdjuntos()) {
            importarAdjunto(adjunto, empleado, resultado);
        }
        return resultado;
    }

    private static void importarAdjunto(GestorCorreoIMAP.AdjuntoDescargado adjunto,
            Trabajador empleado, Resultado resultado) throws SQLException {
        if (RegistroImportacionCorreo.contenidoYaImportado(adjunto.getHashSha256(), adjunto.getIdAdjunto())) {
            RegistroImportacionCorreo.registrar(adjunto, RegistroImportacionCorreo.Estado.DUPLICADO, 0, null);
            try {
                Files.deleteIfExists(adjunto.getArchivo());
            } catch (IOException ignorada) {
                // Si no se puede borrar, solo queda una copia adicional en "Rotas".
            }
            resultado.duplicados++;
            return;
        }

        try {
            List<RegistroTurno> turnos = LectorPDF.procesarPDF(adjunto.getArchivo().toFile(), empleado);
            if (turnos.isEmpty()) {
                throw new IOException("El PDF no contiene turnos para " + empleado.getApellidos() + ".");
            }

            for (RegistroTurno turno : turnos) {
                BaseDeDatos.guardarOActualizarTurno(turno);
            }

            RegistroImportacionCorreo.registrar(
                    adjunto, RegistroImportacionCorreo.Estado.IMPORTADO, turnos.size(), null);
            resultado.archivosImportados++;
            resultado.turnosImportados += turnos.size();
        } catch (IOException | RuntimeException ex) {
            // Un PDF malformado no debe interrumpir la importación del resto.
            String mensaje = (ex.getMessage() != null) ? ex.getMessage() : ex.getClass().getSimpleName();
            RegistroImportacionCorreo.registrar(
                    adjunto, RegistroImportacionCorreo.Estado.ERROR, 0, mensaje);
            resultado.errores.add(adjunto.getNombreOriginal() + ": " + mensaje);
        }
    }

    /**
     * Resumen del proceso de importación por correo para mostrar al usuario.
     */
    public static final class Resultado {

        private int mensajesCoincidentes;
        private int archivosImportados;
        private int duplicados;
        private int turnosImportados;
        private final List<String> errores = new ArrayList<>();

        /**
         * Devuelve el número de correos encontrados del remitente configurado.
         *
         * @return total de mensajes coincidentes.
         */
        public int getMensajesCoincidentes() {
            return mensajesCoincidentes;
        }

        /**
         * Devuelve el número de archivos PDF importados correctamente.
         *
         * @return total de archivos importados.
         */
        public int getArchivosImportados() {
            return archivosImportados;
        }

        /**
         * Devuelve el número de archivos PDF omitidos por tener contenido duplicado.
         *
         * @return total de duplicados detectados.
         */
        public int getDuplicados() {
            return duplicados;
        }

        /**
         * Devuelve el total de turnos guardados o actualizados en la base de datos.
         *
         * @return total de turnos importados.
         */
        public int getTurnosImportados() {
            return turnosImportados;
        }

        /**
         * Devuelve la lista inmutable de errores registrados durante la sincronización.
         *
         * @return lista de mensajes de error.
         */
        public List<String> getErrores() {
            return Collections.unmodifiableList(errores);
        }

        /**
         * Indica si hubo algún archivo importado, duplicado o error durante el proceso.
         *
         * @return {@code true} si existió alguna novedad relevante.
         */
        public boolean hayNovedades() {
            return archivosImportados > 0 || duplicados > 0 || !errores.isEmpty();
        }
    }
}
