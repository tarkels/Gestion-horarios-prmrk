package com.mycompany.apphorario;

import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import javax.mail.FetchProfile;
import javax.mail.Folder;
import javax.mail.Message;
import javax.mail.MessagingException;
import javax.mail.Multipart;
import javax.mail.Part;
import javax.mail.Session;
import javax.mail.Store;
import javax.mail.UIDFolder;
import javax.mail.internet.MimeUtility;
import javax.mail.search.FromStringTerm;

/**
 * Cliente IMAP en modo solo lectura encargado de localizar los correos de
 * cuadrantes del remitente configurado y descargar sus adjuntos PDF en la
 * carpeta local {@code Rotas}.
 *
 * <p>No interpreta el contenido de los PDF ni accede a la base de datos; esa
 * coordinación corresponde a {@link ImportadorCorreo}.</p>
 */
public final class GestorCorreoIMAP {

    private static final Pattern PATRON_ASUNTO = Pattern.compile("(?i)\\brota\\s*week");
    private static final Path CARPETA_ROTAS = Paths.get("Rotas");
    private static final String CARPETA_IMAP = "INBOX";
    private static final int MAX_LONGITUD_NOMBRE = 100;

    private GestorCorreoIMAP() {
    }

    // -------------------------------------------------------------------------
    // API pública
    // -------------------------------------------------------------------------

    /**
     * Busca en {@code INBOX} los correos del remitente cuyo asunto coincida con
     * {@code rota week} y descarga los PDF seleccionados por el predicado.
     *
     * @param usuario dirección de correo de la cuenta IMAP.
     * @param password contraseña o contraseña de aplicación.
     * @param host servidor IMAP.
     * @param puerto puerto IMAP con SSL/TLS.
     * @param remitente dirección del remitente a filtrar en el servidor.
     * @param debeDescargar predicado que recibe el identificador único de cada adjunto y decide si se descarga.
     * @return resultado con mensajes coincidentes, adjuntos descargados y posibles errores.
     * @throws MessagingException si falla la conexión o la lectura del buzón IMAP.
     * @throws IOException si no se puede crear la carpeta de destino {@code Rotas}.
     */
    public static ResultadoDescarga descargarCuadrantes(
            String usuario,
            char[] password,
            String host,
            int puerto,
            String remitente,
            Predicate<String> debeDescargar) throws MessagingException, IOException {

        Files.createDirectories(CARPETA_ROTAS);

        ResultadoDescarga resultado = new ResultadoDescarga();
        Session session = Session.getInstance(crearPropiedades(host, puerto));

        try (Store store = session.getStore("imaps")) {
            store.connect(host, puerto, usuario, new String(password));

            Folder inbox = store.getFolder(CARPETA_IMAP);
            // Solo lectura: la aplicación nunca modifica ni borra correos.
            inbox.open(Folder.READ_ONLY);

            try {
                UIDFolder carpetaUid = (UIDFolder) inbox;
                long uidValidity = carpetaUid.getUIDValidity();

                Message[] mensajes = inbox.search(new FromStringTerm(remitente));

                // Pedimos de golpe asunto, fecha y UID para evitar una petición por mensaje.
                FetchProfile perfil = new FetchProfile();
                perfil.add(FetchProfile.Item.ENVELOPE);
                perfil.add(UIDFolder.FetchProfileItem.UID);
                inbox.fetch(mensajes, perfil);

                for (Message mensaje : mensajes) {
                    String asunto = mensaje.getSubject();
                    if (asunto == null || !PATRON_ASUNTO.matcher(asunto).find()) {
                        continue;
                    }
                    resultado.mensajesCoincidentes++;

                    long uid = carpetaUid.getUID(mensaje);
                    String prefijoId = usuario.trim().toLowerCase(Locale.ROOT)
                            + "/" + CARPETA_IMAP + "/" + uidValidity + "/" + uid;

                    procesarMensaje(mensaje, asunto, uid, prefijoId, debeDescargar, resultado);
                }
            } finally {
                if (inbox.isOpen()) {
                    inbox.close(false);
                }
            }
        }
        return resultado;
    }

    /**
     * Comprueba que las credenciales y los parámetros del servidor permiten
     * abrir {@code INBOX} en modo solo lectura.
     *
     * @param usuario dirección de correo de la cuenta IMAP.
     * @param password contraseña o contraseña de aplicación.
     * @param host servidor IMAP.
     * @param puerto puerto IMAP con SSL/TLS.
     * @throws MessagingException si la autenticación o la conexión fallan.
     */
    public static void probarConexion(String usuario, char[] password, String host, int puerto)
            throws MessagingException {
        Session session = Session.getInstance(crearPropiedades(host, puerto));

        try (Store store = session.getStore("imaps")) {
            store.connect(host, puerto, usuario, new String(password));

            Folder inbox = store.getFolder(CARPETA_IMAP);
            try {
                inbox.open(Folder.READ_ONLY);
            } finally {
                if (inbox.isOpen()) {
                    inbox.close(false);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Métodos internos y auxiliares
    // -------------------------------------------------------------------------

    static String sanearNombre(String nombre) {
        String soloNombre = nombre.replace('\\', '/');
        soloNombre = soloNombre.substring(soloNombre.lastIndexOf('/') + 1);

        String limpio = soloNombre
                .replaceAll("[:*?\"<>|\\p{Cntrl}]", "_")
                .replaceAll("\\s+", " ")
                .trim();

        while (limpio.startsWith(".")) {
            limpio = limpio.substring(1);
        }
        if (limpio.length() > MAX_LONGITUD_NOMBRE) {
            limpio = limpio.substring(0, MAX_LONGITUD_NOMBRE);
        }
        if (!limpio.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            limpio = limpio + ".pdf";
        }
        return ".pdf".equals(limpio) ? "cuadrante.pdf" : limpio;
    }

    private static void procesarMensaje(Message mensaje, String asunto, long uid,
            String prefijoId, Predicate<String> debeDescargar, ResultadoDescarga resultado) {
        List<Part> pdfs = new ArrayList<>();
        try {
            buscarPdfs(mensaje, pdfs);
        } catch (MessagingException | IOException ex) {
            resultado.errores.add("«" + asunto + "»: no se pudo leer el mensaje (" + ex.getMessage() + ")");
            return;
        }

        for (int i = 0; i < pdfs.size(); i++) {
            String idAdjunto = prefijoId + "/" + i;
            if (!debeDescargar.test(idAdjunto)) {
                continue;
            }
            try {
                resultado.adjuntos.add(guardarAdjunto(pdfs.get(i), mensaje, asunto, uid, i, idAdjunto));
            } catch (MessagingException | IOException ex) {
                resultado.errores.add("«" + asunto + "», adjunto " + (i + 1) + ": " + ex.getMessage());
            }
        }
    }

    private static void buscarPdfs(Part parte, List<Part> encontrados)
            throws MessagingException, IOException {
        if (parte.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) parte.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                buscarPdfs(multipart.getBodyPart(i), encontrados);
            }
        } else if (parte.isMimeType("message/rfc822")) {
            buscarPdfs((Part) parte.getContent(), encontrados);
        } else if (esPdf(parte)) {
            encontrados.add(parte);
        }
    }

    private static boolean esPdf(Part parte) throws MessagingException {
        if (parte.isMimeType("application/pdf")) {
            return true;
        }
        String nombre = nombreDecodificado(parte);
        return nombre != null && nombre.toLowerCase(Locale.ROOT).endsWith(".pdf");
    }

    private static String nombreDecodificado(Part parte) throws MessagingException {
        String nombre = parte.getFileName();
        if (nombre == null) {
            return null;
        }
        try {
            return MimeUtility.decodeText(nombre);
        } catch (UnsupportedEncodingException ex) {
            return nombre;
        }
    }

    private static AdjuntoDescargado guardarAdjunto(Part parte, Message mensaje,
            String asunto, long uid, int indice, String idAdjunto)
            throws MessagingException, IOException {
        String nombreOriginal = nombreDecodificado(parte);
        if (nombreOriginal == null || nombreOriginal.isBlank()) {
            nombreOriginal = "cuadrante.pdf";
        }

        Date fecha = (mensaje.getReceivedDate() != null)
                ? mensaje.getReceivedDate()
                : mensaje.getSentDate();
        String prefijoFecha = (fecha != null)
                ? new SimpleDateFormat("yyyy-MM-dd").format(fecha)
                : "sin-fecha";

        String nombreSeguro = prefijoFecha + "_" + uid + "_" + indice + "_" + sanearNombre(nombreOriginal);
        Path carpeta = CARPETA_ROTAS.toAbsolutePath().normalize();
        Path destino = carpeta.resolve(nombreSeguro).normalize();

        // Defensa extra frente a rutas que intenten salir de "Rotas".
        if (!destino.getParent().equals(carpeta)) {
            throw new IOException("Nombre de adjunto no válido: " + nombreOriginal);
        }

        Path temporal = Files.createTempFile(carpeta, "descarga-", ".part");
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            try (InputStream entrada = new DigestInputStream(parte.getInputStream(), sha256)) {
                Files.copy(entrada, temporal, StandardCopyOption.REPLACE_EXISTING);
            }
            if (Files.size(temporal) == 0) {
                throw new IOException("El adjunto está vacío.");
            }
            moverArchivo(temporal, destino);

            String hash = HexFormat.of().formatHex(sha256.digest());
            return new AdjuntoDescargado(idAdjunto, asunto, fecha, nombreOriginal, destino, hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        } finally {
            Files.deleteIfExists(temporal);
        }
    }

    private static void moverArchivo(Path origen, Path destino) throws IOException {
        try {
            Files.move(origen, destino, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(origen, destino, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static Properties crearPropiedades(String host, int puerto) {
        Properties props = new Properties();
        props.setProperty("mail.store.protocol", "imaps");
        props.setProperty("mail.imaps.host", host);
        props.setProperty("mail.imaps.port", Integer.toString(puerto));
        props.setProperty("mail.imaps.ssl.enable", "true");
        props.setProperty("mail.imaps.ssl.checkserveridentity", "true");
        props.setProperty("mail.imaps.connectiontimeout", "10000");
        props.setProperty("mail.imaps.timeout", "30000");
        props.setProperty("mail.imaps.writetimeout", "15000");
        return props;
    }

    // -------------------------------------------------------------------------
    // Clases de resultado
    // -------------------------------------------------------------------------

    /**
     * Representa un adjunto PDF descargado en disco junto con sus metadatos y
     * su huella SHA-256.
     */
    public static final class AdjuntoDescargado {

        private final String idAdjunto;
        private final String asunto;
        private final Date fechaCorreo;
        private final String nombreOriginal;
        private final Path archivo;
        private final String hashSha256;

        AdjuntoDescargado(String idAdjunto, String asunto, Date fechaCorreo,
                String nombreOriginal, Path archivo, String hashSha256) {
            this.idAdjunto = idAdjunto;
            this.asunto = asunto;
            this.fechaCorreo = fechaCorreo;
            this.nombreOriginal = nombreOriginal;
            this.archivo = archivo;
            this.hashSha256 = hashSha256;
        }

        /**
         * Devuelve el identificador único del adjunto en el buzón.
         *
         * @return identificador compuesto por cuenta, carpeta, UIDVALIDITY, UID e índice.
         */
        public String getIdAdjunto() {
            return idAdjunto;
        }

        /**
         * Devuelve el asunto del correo electrónico de origen.
         *
         * @return asunto del mensaje.
         */
        public String getAsunto() {
            return asunto;
        }

        /**
         * Devuelve la fecha de recepción o envío del correo.
         *
         * @return fecha del correo, o {@code null} si no estaba disponible.
         */
        public Date getFechaCorreo() {
            return fechaCorreo;
        }

        /**
         * Devuelve el nombre original decodificado del archivo adjunto.
         *
         * @return nombre original del PDF.
         */
        public String getNombreOriginal() {
            return nombreOriginal;
        }

        /**
         * Devuelve la ruta local donde se ha guardado el PDF descargado.
         *
         * @return ruta del archivo en la carpeta {@code Rotas}.
         */
        public Path getArchivo() {
            return archivo;
        }

        /**
         * Devuelve el resumen SHA-256 en hexadecimal del archivo descargado.
         *
         * @return hash SHA-256 del contenido.
         */
        public String getHashSha256() {
            return hashSha256;
        }
    }

    /**
     * Resumen devuelto por {@link #descargarCuadrantes}.
     */
    public static final class ResultadoDescarga {

        private int mensajesCoincidentes;
        private final List<AdjuntoDescargado> adjuntos = new ArrayList<>();
        private final List<String> errores = new ArrayList<>();

        /**
         * Devuelve el número de correos cuyo asunto coincidió con el patrón de cuadrantes.
         *
         * @return total de mensajes coincidentes.
         */
        public int getMensajesCoincidentes() {
            return mensajesCoincidentes;
        }

        /**
         * Devuelve la lista inmutable de adjuntos PDF descargados.
         *
         * @return lista de adjuntos descargados.
         */
        public List<AdjuntoDescargado> getAdjuntos() {
            return Collections.unmodifiableList(adjuntos);
        }

        /**
         * Devuelve la lista inmutable de errores ocurridos durante la descarga.
         *
         * @return lista de descripciones de error.
         */
        public List<String> getErrores() {
            return Collections.unmodifiableList(errores);
        }
    }
}