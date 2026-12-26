package com.mycompany.apphorario;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.WString;
import com.sun.jna.platform.win32.WinBase.FILETIME;
import com.sun.jna.ptr.PointerByReference;
import com.sun.jna.win32.StdCallLibrary;
import java.util.Arrays;
import java.util.Locale;

/**
 * Gestiona el almacenamiento seguro de la contraseña IMAP en el Administrador
 * de Credenciales de Windows mediante JNA ({@code Advapi32.dll}).
 *
 * <p>Las contraseñas se almacenan como credenciales genéricas locales bajo el
 * prefijo {@code Apphorario/CorreoIMAP/} codificadas en UTF-16LE, limpiando los
 * buffers temporales en memoria tras cada operación.</p>
 */
public final class AlmacenCredencialesCorreo {

    private static final int CRED_TYPE_GENERIC = 1;
    private static final int CRED_PERSIST_LOCAL_MACHINE = 2;
    private static final int ERROR_NOT_FOUND = 1168;
    private static final int MAX_CARACTERES_PASSWORD = 1280;
    private static final int MAX_BYTES_CREDENTIAL_BLOB = MAX_CARACTERES_PASSWORD * 2;
    private static final String PREFIJO = "Apphorario/CorreoIMAP/";

    private AlmacenCredencialesCorreo() {
    }

    /**
     * Indica si el almacenamiento nativo de credenciales está disponible en el
     * sistema operativo actual.
     *
     * @return {@code true} si la aplicación se ejecuta sobre Windows.
     */
    public static boolean disponible() {
        return Platform.isWindows();
    }

    /**
     * Guarda o actualiza la contraseña de una cuenta de correo en el
     * Administrador de Credenciales de Windows.
     *
     * @param usuario dirección de correo asociada a la credencial.
     * @param password contraseña o contraseña de aplicación a almacenar.
     * @throws UnsupportedOperationException si el sistema operativo no es
     * Windows.
     * @throws IllegalArgumentException si el usuario está vacío o la contraseña
     * es nula, vacía o supera el límite permitido.
     * @throws IllegalStateException si la API de Windows devuelve un error al
     * escribir la credencial.
     */
    public static void guardar(String usuario, char[] password) {
        comprobarWindows();
        String destino = destino(usuario);

        if (password == null || password.length == 0) {
            throw new IllegalArgumentException("La contraseña no puede estar vacía.");
        }
        if (password.length > MAX_CARACTERES_PASSWORD) {
            throw new IllegalArgumentException("La contraseña supera el tamaño permitido.");
        }

        byte[] bytes = codificar(password);

        try (Memory memoria = new Memory(bytes.length)) {
            memoria.write(0, bytes, 0, bytes.length);

            Credencial credencial = new Credencial();
            credencial.Type = CRED_TYPE_GENERIC;
            credencial.TargetName = new WString(destino);
            credencial.UserName = new WString(usuario.trim());
            credencial.CredentialBlobSize = bytes.length;
            credencial.CredentialBlob = memoria;
            credencial.Persist = CRED_PERSIST_LOCAL_MACHINE;

            try {
                if (!Api.INSTANCE.CredWriteW(credencial, 0)) {
                    throw errorWindows("guardar");
                }
            } finally {
                memoria.clear();
            }
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * Recupera la contraseña almacenada en Windows para la cuenta indicada.
     *
     * @param usuario dirección de correo cuya credencial se desea consultar.
     * @return arreglo de caracteres con la contraseña recuperada, o arreglo
     * vacío si no existe credencial guardada.
     * @throws UnsupportedOperationException si el sistema operativo no es
     * Windows.
     * @throws IllegalArgumentException si el usuario es nulo o está en blanco.
     * @throws IllegalStateException si ocurre un error de Windows o la
     * credencial tiene un formato inválido.
     */
    public static char[] recuperar(String usuario) {
        comprobarWindows();

        PointerByReference referencia = new PointerByReference();
        boolean correcto = Api.INSTANCE.CredReadW(
                new WString(destino(usuario)),
                CRED_TYPE_GENERIC,
                0,
                referencia);

        if (!correcto) {
            int codigo = Native.getLastError();
            if (codigo == ERROR_NOT_FOUND) {
                return new char[0];
            }
            throw new IllegalStateException(
                    "No se pudo recuperar la credencial. Código de Windows: " + codigo);
        }

        Pointer bloque = referencia.getValue();
        Credencial credencial = null;
        byte[] bytes = null;

        try {
            credencial = new Credencial(bloque);
            int longitud = credencial.CredentialBlobSize;

            if (longitud < 0 || longitud > MAX_BYTES_CREDENTIAL_BLOB || longitud % 2 != 0) {
                throw new IllegalStateException("La credencial guardada tiene un formato no válido.");
            }
            if (longitud == 0) {
                return new char[0];
            }
            if (credencial.CredentialBlob == null) {
                throw new IllegalStateException("La credencial guardada no contiene datos.");
            }

            bytes = credencial.CredentialBlob.getByteArray(0, longitud);
            return decodificar(bytes);
        } finally {
            if (bytes != null) {
                Arrays.fill(bytes, (byte) 0);
            }
            try {
                if (credencial != null
                        && credencial.CredentialBlob != null
                        && credencial.CredentialBlobSize > 0
                        && credencial.CredentialBlobSize <= MAX_BYTES_CREDENTIAL_BLOB) {
                    credencial.CredentialBlob.clear(credencial.CredentialBlobSize);
                }
            } finally {
                Api.INSTANCE.CredFree(bloque);
            }
        }
    }

    /**
     * Elimina la credencial almacenada en Windows para la cuenta indicada. Si
     * no existía ninguna credencial guardada, la operación finaliza sin error.
     *
     * @param usuario dirección de correo cuya credencial se desea eliminar.
     * @throws UnsupportedOperationException si el sistema operativo no es
     * Windows.
     * @throws IllegalArgumentException si el usuario es nulo o está en blanco.
     * @throws IllegalStateException si Windows devuelve un error distinto de
     * {@code ERROR_NOT_FOUND}.
     */
    public static void eliminar(String usuario) {
        comprobarWindows();

        boolean correcto = Api.INSTANCE.CredDeleteW(
                new WString(destino(usuario)),
                CRED_TYPE_GENERIC,
                0);

        if (!correcto) {
            int codigo = Native.getLastError();
            if (codigo != ERROR_NOT_FOUND) {
                throw new IllegalStateException(
                        "No se pudo eliminar la credencial. Código de Windows: " + codigo);
            }
        }
    }

    private static String destino(String usuario) {
        if (usuario == null || usuario.isBlank()) {
            throw new IllegalArgumentException("La cuenta de correo no puede estar vacía.");
        }
        return PREFIJO + usuario.trim().toLowerCase(Locale.ROOT);
    }

    private static void comprobarWindows() {
        if (!disponible()) {
            throw new UnsupportedOperationException(
                    "El almacenamiento de credenciales solo está disponible en Windows.");
        }
    }

    private static IllegalStateException errorWindows(String operacion) {
        int codigo = Native.getLastError();
        return new IllegalStateException(
                "No se pudo " + operacion + " la credencial. Código de Windows: " + codigo);
    }

    private static byte[] codificar(char[] caracteres) {
        byte[] bytes = new byte[caracteres.length * 2];
        for (int i = 0; i < caracteres.length; i++) {
            bytes[i * 2] = (byte) caracteres[i];
            bytes[i * 2 + 1] = (byte) (caracteres[i] >>> 8);
        }
        return bytes;
    }

    private static char[] decodificar(byte[] bytes) {
        char[] caracteres = new char[bytes.length / 2];
        for (int i = 0; i < caracteres.length; i++) {
            caracteres[i] = (char) ((bytes[i * 2] & 0xff)
                    | ((bytes[i * 2 + 1] & 0xff) << 8));
        }
        return caracteres;
    }

    /**
     * Definición JNA de las funciones nativas de {@code Advapi32.dll} usadas
     * para leer, escribir y eliminar credenciales en Windows.
     */
    public interface CredencialesWindows extends StdCallLibrary {

        /**
         * Crea o actualiza una credencial en el almacén de Windows.
         *
         * @param credencial estructura con los datos de la credencial.
         * @param flags indicadores adicionales de la API nativa.
         * @return {@code true} si la escritura fue correcta.
         */
        boolean CredWriteW(Credencial credencial, int flags);

        /**
         * Lee una credencial almacenada en Windows.
         *
         * @param destino nombre de destino de la credencial.
         * @param tipo tipo de credencial de Windows.
         * @param flags indicadores adicionales de la API nativa.
         * @param resultado puntero de salida con la estructura devuelta por
         * Windows.
         * @return {@code true} si la credencial se encontró y leyó
         * correctamente.
         */
        boolean CredReadW(WString destino, int tipo, int flags, PointerByReference resultado);

        /**
         * Elimina una credencial del almacén de Windows.
         *
         * @param destino nombre de destino de la credencial.
         * @param tipo tipo de credencial de Windows.
         * @param flags indicadores adicionales de la API nativa.
         * @return {@code true} si la eliminación fue correcta.
         */
        boolean CredDeleteW(WString destino, int tipo, int flags);

        /**
         * Libera el bloque de memoria nativo devuelto por {@link #CredReadW}.
         *
         * @param memoria puntero al bloque asignado por Windows.
         */
        void CredFree(Pointer memoria);
    }

    private static final class Api {

        private static final CredencialesWindows INSTANCE
                = Native.load("Advapi32", CredencialesWindows.class);
    }

    /**
     * Mapeo JNA de la estructura nativa {@code CREDENTIALW} de Windows.
     */
    @Structure.FieldOrder({
        "Flags",
        "Type",
        "TargetName",
        "Comment",
        "LastWritten",
        "CredentialBlobSize",
        "CredentialBlob",
        "Persist",
        "AttributeCount",
        "Attributes",
        "TargetAlias",
        "UserName"
    })
    public static class Credencial extends Structure {

        /**
         * Indicadores de la credencial en Windows.
         */
        public int Flags;
        /**
         * Tipo de credencial (por ejemplo, genérica).
         */
        public int Type;
        /**
         * Nombre único que identifica la credencial.
         */
        public WString TargetName;
        /**
         * Comentario opcional asociado a la credencial.
         */
        public WString Comment;
        /**
         * Marca temporal de última escritura.
         */
        public FILETIME LastWritten = new FILETIME();
        /**
         * Tamaño en bytes del bloque secreto.
         */
        public int CredentialBlobSize;
        /**
         * Puntero al bloque de bytes de la contraseña.
         */
        public Pointer CredentialBlob;
        /**
         * Ámbito de persistencia de la credencial en Windows.
         */
        public int Persist;
        /**
         * Número de atributos personalizados.
         */
        public int AttributeCount;
        /**
         * Puntero a los atributos personalizados.
         */
        public Pointer Attributes;
        /**
         * Alias opcional del destino.
         */
        public WString TargetAlias;
        /**
         * Nombre de usuario asociado a la credencial.
         */
        public WString UserName;

        /**
         * Crea una estructura vacía para operaciones de escritura.
         */
        public Credencial() {
        }

        /**
         * Crea y lee una estructura a partir de un puntero nativo devuelto por
         * Windows.
         *
         * @param pointer puntero nativo al bloque de memoria de
         * {@code CREDENTIALW}.
         */
        public Credencial(Pointer pointer) {
            super(pointer);
            read();
        }
    }
}
