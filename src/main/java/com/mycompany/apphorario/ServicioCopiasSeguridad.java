package com.mycompany.apphorario;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Servicio de copias de seguridad independiente de la interfaz gráfica.
 */
public class ServicioCopiasSeguridad {

    // Configuración común a todas las copias.
    private static final DateTimeFormatter FORMATO_FECHA =
            DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss");
    private static final int VERSION_FORMATO = 1;
    private static final int MAX_INTENTOS_PUBLICACION = 32;
    private static final String VERSION_APLICACION = "1.4-SNAPSHOT";
    private static final String NOMBRE_BD = "primark_horarios.db";
    private static final String NOMBRE_FESTIVOS = "festivos.txt";
    private static final String NOMBRE_METADATA = "metadata.properties";
    // Límites del formato 1, en bytes. También se aplican durante la lectura.
    private static final long MAX_BD = 256L * 1024 * 1024;
    private static final long MAX_FESTIVOS = 1024 * 1024;
    private static final long MAX_METADATA = 16 * 1024;
    private static final long MAX_ZIP = 260L * 1024 * 1024;

    /** Motivo de la copia y número de copias recientes que se conservarán por tipo. */
    public enum TipoCopia {
        MANUAL,
        AUTOMATICA(30),
        PRE_IMPORTACION(20),
        PRE_RESTAURACION(5);

        private final OptionalInt limiteConservacion;

        // Sin límite: la limpieza automática debe omitir este tipo.
        TipoCopia() {
            this.limiteConservacion = OptionalInt.empty();
        }

        TipoCopia(int limite) {
            if (limite <= 0) {
                throw new IllegalArgumentException("El límite debe ser positivo.");
            }
            this.limiteConservacion = OptionalInt.of(limite);
        }

        /** Devuelve el límite de copias, o un valor vacío si no hay límite. */
        public OptionalInt getLimiteConservacion() {
            return limiteConservacion;
        }
    }

    /** Datos de una copia validada, sin dependencias de Swing. */
    public record InformacionCopia(Path archivo, TipoCopia tipo, OffsetDateTime fechaCreacion,
                                   long tamanoBytes, String versionAplicacion,
                                   boolean incluyeFestivos, boolean gestionada) {}

    /** Una copia no verificable nunca cuenta para el límite ni se borra. */
    public record InventarioCopias(List<InformacionCopia> validas, List<Path> noVerificadas) {
        public InventarioCopias {
            validas = List.copyOf(validas);
            noVerificadas = List.copyOf(noVerificadas);
        }
    }

    /** Metodo para obtener la ruta de las copias al crear copia manual. */     
    public Path getDirectorioCopias() {
        return directorioCopias.toAbsolutePath().normalize();
    }

    // Rutas propias de cada instancia del servicio.
    private final Path rutaBaseDatos;
    private final Path rutaFestivos;
    private final Path directorioCopias;

    /**
     * Configura las rutas sin abrir la base de datos ni crear archivos.
     *
     * @param rutaBaseDatos archivo de la base de datos SQLite
     * @param rutaFestivos archivo de festivos, aunque todavía no exista
     * @param directorioCopias carpeta de destino predeterminada
     * @throws NullPointerException si alguna de las rutas es nula
     */
    public ServicioCopiasSeguridad(Path rutaBaseDatos, Path rutaFestivos,
                                  Path directorioCopias) {
        this.rutaBaseDatos = Objects.requireNonNull(
                rutaBaseDatos, "Falta la ruta de la base de datos.");
        this.rutaFestivos = Objects.requireNonNull(
                rutaFestivos, "Falta la ruta del archivo de festivos.");
        this.directorioCopias = Objects.requireNonNull(
                directorioCopias, "Falta el directorio de copias.");
    }

    /**
     * Crea una copia en la carpeta configurada, con nombre automático.
     * @param tipo motivo de la copia
     * @return ruta absoluta del ZIP publicado
     * @throws IOException si falla la preparación o publicación de los archivos
     * @throws SQLException si falla la copia o validación de SQLite
     */
    public Path crearCopia(TipoCopia tipo) throws IOException, SQLException {
        Objects.requireNonNull(tipo, "Falta el tipo de copia.");
        crearDirectorioSiNoExiste();
        Path destino = directorioCopias.resolve(generarNombreCopia(tipo));
        return prepararCopia(destino.toAbsolutePath(), tipo, true);
    }

    /**
     * Guarda la copia con el nombre exacto elegido, sin sustituir archivos.
     * @param destino ruta del archivo .zip, no solo la carpeta
     * @param tipo motivo de la copia
     * @return ruta absoluta del ZIP publicado
     * @throws FileAlreadyExistsException si el nombre está ocupado
     * @throws IOException si el destino no es válido o falla la copia de archivos
     * @throws SQLException si falla la copia o validación de SQLite
     */
    public Path crearCopia(Path destino, TipoCopia tipo) throws IOException, SQLException {
        Objects.requireNonNull(tipo, "Falta el tipo de copia.");
        Path archivo = Objects.requireNonNull(destino, "Falta el destino ZIP.").toAbsolutePath();
        if (archivo.getFileName() == null
                || !archivo.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IOException("El destino debe ser un archivo .zip: " + archivo);
        }
        if (Files.exists(archivo, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileAlreadyExistsException(archivo.toString());
        }
        Files.createDirectories(archivo.getParent());
        return prepararCopia(archivo, tipo, false);
    }

    /**
     * Comprueba una copia sin modificar la base ni los festivos en uso.
     * @return true solo si el ZIP supera todas las comprobaciones; los fallos se registran
     */
    public boolean validarCopia(Path archivoZip) {
        Objects.requireNonNull(archivoZip, "Falta la ruta de la copia.");
        try {
            comprobarCopia(archivoZip);
            return true;
        } catch (IOException | SQLException error) {
            System.getLogger(ServicioCopiasSeguridad.class.getName()).log(
                    System.Logger.Level.WARNING, "No se pudo validar la copia: " + error.getMessage());
            return false;
        }
    }

    /**
     * Restaura todos los registros de horarios y el estado de festivos, sin cambiar
     * el fichero SQLite bajo conexiones abiertas. Requiere una base actual válida.
     * Ejecutar tras confirmar con el usuario y detener las importaciones en curso.
     * @param archivoZip copia elegida por el usuario
     * @return ZIP PRE_RESTAURACION verificado que permite deshacer la operación
     * @throws IOException si la copia o el almacenamiento no son utilizables
     * @throws SQLException si no se puede reservar, restaurar o verificar SQLite
     */
    public Path restaurarCopia(Path archivoZip) throws IOException, SQLException {
        Objects.requireNonNull(archivoZip, "Falta la copia que se quiere restaurar.");
        Path temporal = Files.createTempDirectory("horarios-restauracion-");
        try {
            extraerYValidarCopia(archivoZip, temporal);
            synchronized (GestorFestivos.class) {
                if (!Files.isRegularFile(rutaBaseDatos, LinkOption.NOFOLLOW_LINKS)
                        || Files.size(rutaBaseDatos) == 0) {
                    throw new IOException("Se necesita una base actual válida para poder volver atrás.");
                }
                boolean existe = !Files.notExists(rutaFestivos, LinkOption.NOFOLLOW_LINKS);
                if (existe && (!Files.isRegularFile(rutaFestivos, LinkOption.NOFOLLOW_LINKS)
                        || Files.isSameFile(rutaFestivos, rutaBaseDatos)
                        || Files.isSameFile(rutaFestivos, archivoZip)
                        || Files.size(rutaFestivos) > MAX_FESTIVOS)) {
                    throw new IOException("Ruta o tamaño de los festivos actuales no válido.");
                }
                Path previa = restaurarEnTransaccion(temporal, existe);
                GestorFestivos.recargarSiCorresponde(rutaFestivos);
                return previa;
            }
        } finally {
            limpiarTemporales(temporal);
        }
    }

    /** La reserva de escritura precede a la copia previa, también en modo WAL. */
    private Path restaurarEnTransaccion(Path temporal, boolean existe)
            throws IOException, SQLException {
        String url = "jdbc:sqlite:" + rutaBaseDatos.toUri().toASCIIString() + "?mode=rw";
        Path festivos = temporal.resolve(NOMBRE_FESTIVOS);
        byte[] anteriores = existe ? Files.readAllBytes(rutaFestivos) : null;
        byte[] nuevos = Files.exists(festivos) ? Files.readAllBytes(festivos) : null;
        try (Connection conexion = DriverManager.getConnection(url);
             Statement sql = conexion.createStatement()) {
            sql.execute("PRAGMA busy_timeout = 1500");
            sql.execute("PRAGMA foreign_keys = ON");
            sql.execute("PRAGMA trusted_schema = OFF");
            try (PreparedStatement adjuntar = conexion.prepareStatement("ATTACH DATABASE ? AS copia")) {
                adjuntar.setString(1, temporal.resolve(NOMBRE_BD).toUri().toASCIIString() + "?mode=ro");
                adjuntar.execute();
            }
            sql.execute("BEGIN IMMEDIATE");
            boolean cambiados = false;
            Path previa = null;
            try {
                previa = crearCopia(TipoCopia.PRE_RESTAURACION);
                restaurarTablas(conexion);
                if (!java.util.Arrays.equals(anteriores, nuevos)) {
                    sustituirFestivos(nuevos);
                    cambiados = true;
                }
                if (nuevos == null ? !Files.notExists(rutaFestivos)
                        : Files.mismatch(festivos, rutaFestivos) != -1) {
                    throw new IOException("Los festivos recuperados no coinciden con la copia.");
                }
                sql.execute("COMMIT");
                return previa;
            } catch (IOException | SQLException | RuntimeException error) {
                if (cambiados) {
                    try {
                        sustituirFestivos(anteriores);
                    } catch (IOException | RuntimeException fallo) {
                        error.addSuppressed(fallo);
                    }
                }
                try {
                    sql.execute("ROLLBACK");
                } catch (SQLException fallo) {
                    error.addSuppressed(fallo);
                }
                if (error.getSuppressed().length > 0) {
                    throw new IOException("Revisar la recuperación manual. Copia previa: " + previa, error);
                }
                throw error;
            }
        }
    }

    /** No ejecuta sentencias de creación procedentes del ZIP ni instala sus triggers. */
    private void restaurarTablas(Connection conexion) throws SQLException {
        try (Statement sql = conexion.createStatement()) {
            boolean correo = existeCorreo(sql, "copia");
            if (correo && !existeCorreo(sql, "main")) {
                sql.execute("""
                        CREATE TABLE main.importacion_correo (
                            id_adjunto TEXT PRIMARY KEY, asunto TEXT, fecha_correo TEXT,
                            nombre_original TEXT, ruta_archivo TEXT, hash_sha256 TEXT,
                            estado TEXT NOT NULL, turnos_importados INTEGER NOT NULL DEFAULT 0,
                            mensaje_error TEXT, fecha_proceso TEXT NOT NULL)
                        """);
            }
            if (existeCorreo(sql, "main")) {
                sql.executeUpdate("DELETE FROM main.importacion_correo");
                if (correo) {
                    recuperarFilas(sql, "importacion_correo");
                }
            }
            sql.executeUpdate("DELETE FROM main.registro_horas");
            sql.executeUpdate("DELETE FROM main.empleado");
            recuperarFilas(sql, "empleado");
            recuperarFilas(sql, "registro_horas");
            validarIntegridad(conexion);
            try (ResultSet errores = sql.executeQuery("PRAGMA main.foreign_key_check")) {
                if (errores.next()) {
                    throw new SQLException("La restauración incumple una clave externa.");
                }
            }
        }
    }

    private boolean existeCorreo(Statement sql, String esquema) throws SQLException {
        try (ResultSet filas = sql.executeQuery("SELECT 1 FROM " + esquema
                + ".sqlite_schema WHERE type='table' AND name='importacion_correo' COLLATE NOCASE")) {
            return filas.next();
        }
    }

    /** Solo se llama con nombres de tabla constantes. Respeta el orden local de las columnas. */
    private void recuperarFilas(Statement sql, String tabla) throws SQLException {
        List<String> locales = columnasDe(sql, "main", tabla);
        List<String> origen = columnasDe(sql, "copia", tabla);
        if (locales.size() != origen.size() || !locales.containsAll(origen)) {
            throw new SQLException("Esquemas distintos en " + tabla + ". Se necesita una migración.");
        }
        String columnas = String.join(", ", locales);
        String fuente = "SELECT " + columnas + " FROM copia." + tabla;
        String destino = "SELECT " + columnas + " FROM main." + tabla;
        sql.executeUpdate("INSERT INTO main." + tabla + " (" + columnas + ") " + fuente);
        try (ResultSet filas = sql.executeQuery("SELECT "
                + "(SELECT count(*) FROM main." + tabla + ") <> (SELECT count(*) FROM copia." + tabla + ")"
                + " OR EXISTS (" + fuente + " EXCEPT " + destino + ")"
                + " OR EXISTS (" + destino + " EXCEPT " + fuente + ")")) {
            if (!filas.next() || filas.getBoolean(1)) {
                throw new SQLException("Contenido restaurado distinto en " + tabla);
            }
        }
    }

    private List<String> columnasDe(Statement sql, String esquema, String tabla) throws SQLException {
        List<String> columnas = new java.util.ArrayList<>();
        try (ResultSet filas = sql.executeQuery("PRAGMA " + esquema + ".table_info(" + tabla + ")")) {
            while (filas.next()) {
                String nombre = filas.getString("name").toLowerCase(Locale.ROOT);
                columnas.add("\"" + nombre.replace("\"", "\"\"") + "\"");
            }
        }
        return columnas;
    }

    /** Un archivo sin festivos en el ZIP significa que no había calendario guardado. */
    private void sustituirFestivos(byte[] contenido) throws IOException {
        Path destino = rutaFestivos.toAbsolutePath();
        if (contenido == null) {
            Files.deleteIfExists(destino);
            return;
        }
        Path provisional = Files.createTempFile(destino.getParent(), ".festivos-", ".part");
        try {
            Files.write(provisional, contenido);
            Files.move(provisional, destino, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            eliminarTemporal(provisional);
        }
    }

    /** Solo ZIP válidos de la carpeta configurada, del más reciente al más antiguo. */
    public List<InformacionCopia> listarCopias() throws IOException {
        return revisarCopias().validas();
    }

    /** Revisa el contenido completo. Ejecutar fuera del hilo gráfico de Swing. */
    public InventarioCopias revisarCopias() throws IOException {
        List<InformacionCopia> validas = new ArrayList<>();
        List<Path> noVerificadas = new ArrayList<>();
        Path carpeta = directorioCopias.toAbsolutePath();
        if (Files.notExists(carpeta, LinkOption.NOFOLLOW_LINKS)) {
            return new InventarioCopias(validas, noVerificadas);
        }
        if (!Files.isDirectory(carpeta, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("La carpeta de copias no es un directorio local ordinario: " + carpeta);
        }
        try (var archivos = Files.newDirectoryStream(carpeta)) {
            for (Path archivo : archivos) {
                if (!archivo.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")
                        || !Files.isRegularFile(archivo, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                try {
                    validas.add(comprobarCopia(archivo));
                } catch (IOException | SQLException error) {
                    noVerificadas.add(archivo);
                }
            }
        } catch (java.nio.file.DirectoryIteratorException error) {
            throw error.getCause();
        }
        validas.sort(Comparator.comparing((InformacionCopia c) -> c.fechaCreacion().toInstant())
                .reversed().thenComparing(InformacionCopia::archivo));
        noVerificadas.sort(Comparator.naturalOrder());
        return new InventarioCopias(validas, noVerificadas);
    }

    /** Solo vista previa. Los ZIP de nombre libre no desplazan a las copias gestionadas. */
    public List<InformacionCopia> previsualizarLimpieza() throws IOException {
        var contadores = new EnumMap<TipoCopia, Integer>(TipoCopia.class);
        List<InformacionCopia> sobrantes = new ArrayList<>();
        for (InformacionCopia copia : listarCopias()) {
            TipoCopia tipo = copia.tipo();
            OptionalInt limite = tipo.getLimiteConservacion();
            if (limite.isEmpty() || !copia.gestionada() || !nombreGestionado(copia)) {
                continue;
            }
            int posicion = contadores.merge(tipo, 1, Integer::sum);
            if (posicion > limite.getAsInt()) {
                sobrantes.add(copia);
            }
        }
        return List.copyOf(sobrantes);
    }

    private boolean nombreGestionado(InformacionCopia copia) {
        String patron = "horarios_" + copia.tipo().name()
                + "_[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}(_[1-9][0-9]*)?\\.zip";
        return copia.archivo().getFileName().toString().matches(patron);
    }

    /** Aplica los límites de TipoCopia solo bajo petición, nunca al listar. */
    public List<Path> eliminarCopiasAntiguas() throws IOException {
        return eliminarCopiasAntiguas(previsualizarLimpieza());
    }

    /**
     * Borra únicamente las copias aprobadas que siguen sobrando tras un nuevo inventario.
     * No acepta rutas arbitrarias: se recorre el inventario local, no la lista recibida.
     * Si hay un error de borrado se interrumpe la limpieza; no es una transacción.
     */
    public List<Path> eliminarCopiasAntiguas(List<InformacionCopia> aprobadas) throws IOException {
        Set<InformacionCopia> seleccion = Set.copyOf(aprobadas);
        List<Path> eliminadas = new ArrayList<>();
        synchronized (GestorFestivos.class) {
            for (InformacionCopia copia : previsualizarLimpieza()) {
                Path archivo = copia.archivo();
                if (seleccion.contains(copia)
                        && Files.isRegularFile(archivo, LinkOption.NOFOLLOW_LINKS)
                        && Files.size(archivo) == copia.tamanoBytes()
                        && Files.deleteIfExists(archivo)) {
                    eliminadas.add(archivo);
                }
            }
        }
        return List.copyOf(eliminadas);
    }

    /** Conserva la causa del fallo para que crearCopia no publique un ZIP inválido. */
    private InformacionCopia comprobarCopia(Path archivoZip) throws IOException, SQLException {
        Path temporal = Files.createTempDirectory("horarios-validacion-");
        try {
            Properties datos = extraerYValidarCopia(archivoZip, temporal);
            return new InformacionCopia(archivoZip, TipoCopia.valueOf(datos.getProperty("tipoCopia")),
                    OffsetDateTime.parse(datos.getProperty("fechaCreacion")), Files.size(archivoZip),
                    datos.getProperty("versionAplicacion"),
                    Boolean.parseBoolean(datos.getProperty("incluyeFestivos")),
                    "true".equals(datos.getProperty("gestionada")));
        } finally {
            limpiarTemporales(temporal);
        }
    }

    /** La restauración podrá reutilizar estos mismos archivos ya comprobados. */
    private Properties extraerYValidarCopia(Path archivoZip, Path temporal)
            throws IOException, SQLException {
        if (!Files.isRegularFile(archivoZip) || !Files.isReadable(archivoZip)
                || Files.size(archivoZip) > MAX_ZIP) {
            throw new IOException("Archivo inaccesible o superior a 260 MiB.");
        }
        Set<String> nombres = new HashSet<>();
        // Contrastar el índice central con las entradas leídas secuencialmente.
        try (ZipFile indice = new ZipFile(archivoZip.toFile());
             ZipInputStream zip = new ZipInputStream(Files.newInputStream(archivoZip))) {
            if (indice.size() < 2 || indice.size() > 3) {
                throw new IOException("Se esperaban dos o tres archivos en el ZIP.");
            }
            ZipEntry entrada;
            while ((entrada = zip.getNextEntry()) != null) {
                String nombre = entrada.getName();
                long limite = switch (nombre) {
                    case NOMBRE_BD -> MAX_BD;
                    case NOMBRE_FESTIVOS -> MAX_FESTIVOS;
                    case NOMBRE_METADATA -> MAX_METADATA;
                    default -> throw new IOException("Entrada no permitida en la copia.");
                };
                ZipEntry registrada = indice.getEntry(nombre);
                if (!nombres.add(nombre) || registrada == null || registrada.isDirectory()
                        || !nombre.equals(registrada.getName()) || registrada.getSize() > limite) {
                    throw new IOException("Entrada repetida, inconsistente o demasiado grande: " + nombre);
                }
                extraerEntrada(zip, registrada, temporal.resolve(nombre), limite);
            }
            if (nombres.size() != indice.size() || !nombres.contains(NOMBRE_BD)
                    || !nombres.contains(NOMBRE_METADATA)) {
                throw new IOException("Falta la base de datos, los metadatos o una entrada del índice.");
            }
        } catch (IllegalArgumentException error) {
            throw new IOException("Nombre o formato ZIP no válido.", error);
        }
        Properties datos = validarMetadatos(temporal, nombres.contains(NOMBRE_FESTIVOS));
        validarBaseDatos(temporal.resolve(NOMBRE_BD));
        return datos;
    }

    /** No confiar solo en el tamaño que declara el índice del ZIP. */
    private void extraerEntrada(ZipInputStream zip, ZipEntry registrada, Path destino,
                                long limite) throws IOException {
        byte[] bloque = new byte[8192];
        long total = 0;
        CRC32 crc = new CRC32();
        try (OutputStream salida = Files.newOutputStream(destino, StandardOpenOption.CREATE_NEW)) {
            int leidos;
            while ((leidos = zip.read(bloque)) != -1) {
                total += leidos;
                if (total > limite) {
                    throw new IOException("Se supera el tamaño permitido: " + registrada.getName());
                }
                crc.update(bloque, 0, leidos);
                salida.write(bloque, 0, leidos);
            }
        }
        if (total != registrada.getSize() || crc.getValue() != registrada.getCrc()) {
            throw new IOException("Tamaño o CRC incorrecto: " + registrada.getName());
        }
    }

    private Properties validarMetadatos(Path temporal, boolean hayFestivos) throws IOException {
        Properties datos = new Properties();
        try (InputStream entrada = Files.newInputStream(temporal.resolve(NOMBRE_METADATA))) {
            datos.load(entrada);
            if (!Integer.toString(VERSION_FORMATO).equals(datos.getProperty("versionFormato"))) {
                throw new IOException("Versión del formato de copia no compatible.");
            }
            if (datos.getProperty("versionAplicacion", "").isBlank()) {
                throw new IOException("Falta la versión de la aplicación.");
            }
            OffsetDateTime.parse(datos.getProperty("fechaCreacion", ""));
            TipoCopia.valueOf(datos.getProperty("tipoCopia", ""));
        } catch (IllegalArgumentException | DateTimeParseException error) {
            throw new IOException("Fecha, tipo de copia o propiedades no válidos.", error);
        }
        if (!Boolean.toString(hayFestivos).equals(datos.getProperty("incluyeFestivos"))
                || hayFestivos != datos.containsKey("sha256." + NOMBRE_FESTIVOS)) {
            throw new IOException("Los metadatos no coinciden con la presencia de festivos.");
        }
        validarHuella(temporal.resolve(NOMBRE_BD), datos);
        if (hayFestivos) {
            validarHuella(temporal.resolve(NOMBRE_FESTIVOS), datos);
        }
        return datos;
    }

    private void validarHuella(Path archivo, Properties datos) throws IOException {
        String esperada = datos.getProperty("sha256." + archivo.getFileName());
        if (!calcularSha256(archivo).equalsIgnoreCase(esperada)) {
            throw new IOException("Falta la huella SHA-256 o no coincide: " + archivo.getFileName());
        }
    }

    /** Cada operación trabaja en una carpeta privada, incluso si coincide con otra. */
    private Path prepararCopia(Path destino, TipoCopia tipo, boolean nombreAutomatico)
            throws IOException, SQLException {
        Path temporal = Files.createTempDirectory("horarios-copia-");
        try {
            boolean incluyeFestivos;
            synchronized (GestorFestivos.class) {
                crearCopiaSQLite(temporal);
                incluyeFestivos = copiarFestivos(temporal);
            }
            crearMetadatos(temporal, tipo, incluyeFestivos,
                    nombreAutomatico && tipo.getLimiteConservacion().isPresent());
            Path provisional = comprimirArchivos(temporal, destino, incluyeFestivos);
            try {
                comprobarCopia(provisional);
                return publicarCopia(provisional, destino, tipo, nombreAutomatico);
            } finally {
                eliminarTemporal(provisional);
            }
        } finally {
            limpiarTemporales(temporal);
        }
    }

    /** Reintenta solo la asignación del nombre, sin volver a comprimir. */
    private Path publicarCopia(Path provisional, Path destino, TipoCopia tipo,
                               boolean nombreAutomatico) throws IOException {
        for (int intento = 1; ; intento++) {
            try {
                return Files.createLink(destino, provisional);
            } catch (FileAlreadyExistsException ocupado) {
                if (!nombreAutomatico || intento >= MAX_INTENTOS_PUBLICACION) {
                    throw ocupado;
                }
                destino = directorioCopias.resolve(generarNombreCopia(tipo)).toAbsolutePath();
            } catch (UnsupportedOperationException error) {
                throw new IOException("El destino no admite enlaces duros: " + destino, error);
            }
        }
    }

    /** Borra solo los archivos de esta operación, incluidos los auxiliares de SQLite. */
    private void limpiarTemporales(Path temporal) {
        for (String nombre : List.of(NOMBRE_METADATA, NOMBRE_FESTIVOS, NOMBRE_BD,
                NOMBRE_BD + "-journal", NOMBRE_BD + "-wal", NOMBRE_BD + "-shm")) {
            eliminarTemporal(temporal.resolve(nombre));
        }
        eliminarTemporal(temporal);
    }

    /** Un fallo de limpieza no debe ocultar la causa original ni invalidar un ZIP publicado. */
    private void eliminarTemporal(Path archivo) {
        try {
            Files.deleteIfExists(archivo);
        } catch (IOException | SecurityException error) {
            System.getLogger(ServicioCopiasSeguridad.class.getName()).log(
                    System.Logger.Level.WARNING, "No se pudo eliminar el temporal: " + archivo, error);
        }
    }

    /**
     * Crea el directorio de copias y los directorios superiores que falten.
     * @throws IOException si la ruta está ocupada por un archivo o no se puede crear
     */
    private void crearDirectorioSiNoExiste() throws IOException {
        Files.createDirectories(directorioCopias);
    }

    /**
     * Propone un nombre para el directorio de copias sin crear ni reservar el ZIP.
     * Al guardar se deberá crear el archivo sin reemplazar uno existente.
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

        while (Files.exists(directorioCopias.resolve(nombre), LinkOption.NOFOLLOW_LINKS)) {
            nombre = base + "_" + sufijo + ".zip";
            sufijo++;
        }

        return nombre;
    }

    /**
     * Genera una instantánea SQLite en la carpeta temporal de esta operación.
     * El llamador se encarga de eliminarla después de comprimir la copia.
     *
     * @param directorioTemporal carpeta de trabajo existente y exclusiva de esta copia
     * @return ruta de la base copiada y validada
     * @throws IOException si el origen no es válido o no se puede reservar el destino
     * @throws SQLException si falla la copia o su validación en SQLite
     */
    private Path crearCopiaSQLite(Path directorioTemporal) throws IOException, SQLException {
        Objects.requireNonNull(directorioTemporal, "Falta el directorio temporal.");
        if (!Files.isRegularFile(rutaBaseDatos) || Files.size(rutaBaseDatos) == 0) {
            throw new IOException("La base de datos no existe, no es un archivo o está vacía: "
                    + rutaBaseDatos);
        }

        // Abrir solo para lectura, sin crear una base nueva si el origen desaparece.
        String url = "jdbc:sqlite:" + rutaBaseDatos.toUri().toASCIIString() + "?mode=ro";
        Path destino = directorioTemporal.resolve(NOMBRE_BD);

        // Reservar un archivo vacío. Si ya existe, fallar antes de entrar en el try.
        Files.createFile(destino);
        try {
            try (Connection conexion = DriverManager.getConnection(url);
                 PreparedStatement sentencia = conexion.prepareStatement("VACUUM INTO ?")) {
                sentencia.setString(1, destino.toAbsolutePath().toString());
                sentencia.execute();
            }
            validarBaseDatos(destino);
        } catch (IOException | SQLException | RuntimeException error) {
            try {
                Files.deleteIfExists(destino);
            } catch (IOException errorLimpieza) {
                error.addSuppressed(errorLimpieza);
            }
            throw error;
        }
        return destino;
    }

    /** Comprueba el archivo, la integridad de SQLite y el esquema mínimo de horarios. */
    private void validarBaseDatos(Path archivoBD) throws IOException, SQLException {
        Objects.requireNonNull(archivoBD, "Falta la ruta de la copia.");
        if (!Files.isRegularFile(archivoBD) || !Files.isReadable(archivoBD)
                || Files.size(archivoBD) == 0) {
            throw new IOException("Copia inexistente, ilegible o vacía: " + archivoBD);
        }

        String url = "jdbc:sqlite:" + archivoBD.toUri().toASCIIString() + "?mode=ro";
        try (Connection conexion = DriverManager.getConnection(url)) {
            validarIntegridad(conexion);
            validarTabla(conexion, "empleado", true, List.of("id"),
                    "nombre", "apellidos", "jornada_semanal", "horas_anuales");
            validarTabla(conexion, "registro_horas", true, List.of("empleado_id", "fecha"),
                    "dia_semana", "hora_entrada", "hora_salida", "minutos_descanso",
                    "horas_complementarias", "tipo_dia", "observaciones",
                    "hora_entrada_real", "hora_salida_real");
            // Las copias anteriores a la importación por correo pueden no tener esta tabla.
            validarTabla(conexion, "importacion_correo", false, List.of("id_adjunto"),
                    "asunto", "fecha_correo", "nombre_original", "ruta_archivo", "hash_sha256",
                    "estado", "turnos_importados", "mensaje_error", "fecha_proceso");
        }
    }

    /** SQLite debe devolver una única fila con el texto "ok". */
    private void validarIntegridad(Connection conexion) throws SQLException {
        try (Statement consulta = conexion.createStatement();
             ResultSet filas = consulta.executeQuery("PRAGMA integrity_check")) {
            if (!filas.next()) {
                throw new SQLException("SQLite no devolvió el resultado de integridad.");
            }
            String resultado = filas.getString(1);
            if (!"ok".equalsIgnoreCase(resultado) || filas.next()) {
                throw new SQLException("Error de integridad en la copia: " + resultado);
            }
        }
    }

    /** La clave incluye sus propias columnas. Se permiten columnas adicionales. */
    private void validarTabla(Connection conexion, String tabla, boolean obligatoria,
                              List<String> clave, String... columnas) throws SQLException {
        String sql = "SELECT type FROM pragma_table_list "
                + "WHERE schema = 'main' AND name = ? COLLATE NOCASE";
        try (PreparedStatement consulta = conexion.prepareStatement(sql)) {
            consulta.setString(1, tabla);
            try (ResultSet filas = consulta.executeQuery()) {
                if (!filas.next()) {
                    if (obligatoria) {
                        throw new SQLException("Falta la tabla obligatoria: " + tabla);
                    }
                    return;
                }
                if (!"table".equals(filas.getString("type"))) {
                    throw new SQLException("Se esperaba una tabla ordinaria: " + tabla);
                }
            }
        }

        Set<String> faltantes = new HashSet<>(List.of(columnas));
        faltantes.addAll(clave);
        int partesClave = 0;
        String info = "SELECT name, pk FROM pragma_table_info(?, 'main')";
        try (PreparedStatement consulta = conexion.prepareStatement(info)) {
            consulta.setString(1, tabla);
            try (ResultSet filas = consulta.executeQuery()) {
                while (filas.next()) {
                    String nombre = filas.getString("name").toLowerCase(Locale.ROOT);
                    faltantes.remove(nombre);
                    int posicion = filas.getInt("pk");
                    if (posicion > 0) {
                        partesClave++;
                        if (posicion > clave.size() || !clave.get(posicion - 1).equals(nombre)) {
                            throw new SQLException("Clave primaria incompatible en " + tabla);
                        }
                    }
                }
            }
        }
        if (!faltantes.isEmpty()) {
            throw new SQLException("Faltan columnas en " + tabla + ": " + faltantes);
        }
        if (partesClave != clave.size()) {
            throw new SQLException("Clave primaria incompleta en " + tabla);
        }
    }

    /** Copia los festivos guardados en disco. Solo su ausencia es opcional. */
    private boolean copiarFestivos(Path directorioTemporal) throws IOException {
        Objects.requireNonNull(directorioTemporal, "Falta el directorio temporal.");
        if (Files.notExists(rutaFestivos, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        if (!Files.isRegularFile(rutaFestivos) || !Files.isReadable(rutaFestivos)) {
            throw new IOException("No se puede leer el archivo de festivos: " + rutaFestivos);
        }
        Files.copy(rutaFestivos, directorioTemporal.resolve(NOMBRE_FESTIVOS));
        return true;
    }

    /** Registra las huellas de los archivos temporales que se incluirán en el ZIP. */
    private void crearMetadatos(Path directorioTemporal, TipoCopia tipo,
                                boolean incluyeFestivos, boolean gestionada) throws IOException {
        Objects.requireNonNull(directorioTemporal, "Falta el directorio temporal.");
        Objects.requireNonNull(tipo, "Falta el tipo de copia.");
        Path base = directorioTemporal.resolve(NOMBRE_BD);
        Path festivos = directorioTemporal.resolve(NOMBRE_FESTIVOS);
        if (!incluyeFestivos && !Files.notExists(festivos, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Hay festivos en la carpeta pero no figuran en la copia.");
        }

        Properties datos = new Properties();
        datos.setProperty("versionFormato", Integer.toString(VERSION_FORMATO));
        datos.setProperty("versionAplicacion", VERSION_APLICACION);
        datos.setProperty("fechaCreacion", OffsetDateTime.now().format(
                DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        datos.setProperty("tipoCopia", tipo.name());
        datos.setProperty("gestionada", Boolean.toString(gestionada));
        datos.setProperty("incluyeFestivos", Boolean.toString(incluyeFestivos));
        datos.setProperty("sha256." + NOMBRE_BD, calcularSha256(base));
        if (incluyeFestivos) {
            datos.setProperty("sha256." + NOMBRE_FESTIVOS, calcularSha256(festivos));
        }

        Path destino = directorioTemporal.resolve(NOMBRE_METADATA);
        try (OutputStream salida = Files.newOutputStream(destino, StandardOpenOption.CREATE_NEW)) {
            datos.store(salida, "Copia de seguridad de horarios");
        }
    }

    /** Lee por bloques para no cargar la base de datos completa en memoria. */
    private String calcularSha256(Path archivo) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 no disponible en esta JVM.", error);
        }
        byte[] bloque = new byte[8192];
        try (InputStream entrada = Files.newInputStream(archivo)) {
            int leidos;
            while ((leidos = entrada.read(bloque)) != -1) {
                digest.update(bloque, 0, leidos);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /**
     * Comprime los archivos en un provisional junto al destino.
     * @param directorioTemporal carpeta con la base validada y sus metadatos
     * @param archivoZip ruta final, incluido el nombre del ZIP
     * @param incluyeFestivos resultado de copiarFestivos
     * @return ruta del .part ya cerrado que el llamador debe publicar y eliminar
     * @throws IOException si falla la compresión
     */
    private Path comprimirArchivos(Path directorioTemporal, Path archivoZip,
                                   boolean incluyeFestivos) throws IOException {
        Path provisional = Files.createTempFile(archivoZip.getParent(), ".horarios-", ".part");
        try (OutputStream salida = Files.newOutputStream(provisional, StandardOpenOption.WRITE);
             ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(salida))) {
            agregarArchivoAlZip(zip, directorioTemporal.resolve(NOMBRE_BD));
            if (incluyeFestivos) {
                agregarArchivoAlZip(zip, directorioTemporal.resolve(NOMBRE_FESTIVOS));
            }
            agregarArchivoAlZip(zip, directorioTemporal.resolve(NOMBRE_METADATA));
        } catch (IOException | RuntimeException error) {
            eliminarTemporal(provisional);
            throw error;
        }
        return provisional;
    }

    /** Añade una entrada en la raíz del ZIP, sin incluir rutas del equipo. */
    private void agregarArchivoAlZip(ZipOutputStream zip, Path archivo) throws IOException {
        if (!Files.isRegularFile(archivo, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("No se puede incluir en la copia: " + archivo);
        }
        zip.putNextEntry(new ZipEntry(archivo.getFileName().toString()));
        Files.copy(archivo, zip);
        zip.closeEntry();
    }
}
