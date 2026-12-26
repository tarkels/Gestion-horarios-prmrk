package com.mycompany.apphorario;

import java.util.Arrays;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/**
 * Gestiona la configuración de la cuenta IMAP utilizada para importar horarios
 * por correo electrónico. El usuario y el remitente se persisten mediante
 * {@link Preferences}, mientras que la contraseña se mantiene en memoria RAM
 * únicamente durante la ejecución actual de la aplicación. Para recordar la
 * contraseña entre cierres en Windows se utiliza {@link AlmacenCredencialesCorreo}.
 */
public final class ConfiguracionCorreo {

    private static final String NODO_CORREO = "correo";
    private static final String CLAVE_USUARIO = "usuario";
    private static final String CLAVE_REMITENTE = "remitente";
    private static final String HOST_IMAP = "imap.gmail.com";
    private static final int PUERTO_IMAP = 993;

    private static final Preferences PREFS
            = Preferences.userNodeForPackage(ConfiguracionCorreo.class).node(NODO_CORREO);

    private static char[] passwordSesion = new char[0];

    private ConfiguracionCorreo() {
    }

    /**
     * Devuelve la dirección de correo configurada para la conexión IMAP.
     *
     * @return cuenta de correo guardada, o cadena vacía si no está configurada.
     */
    public static String getUsuario() {
        return PREFS.get(CLAVE_USUARIO, "");
    }

    /**
     * Devuelve el remitente esperado de los correos con horarios en PDF.
     *
     * @return dirección del remitente, o cadena vacía si no está configurada.
     */
    public static String getRemitente() {
        return PREFS.get(CLAVE_REMITENTE, "");
    }

    /**
     * Devuelve el servidor IMAP utilizado para la conexión.
     *
     * @return nombre del host IMAP.
     */
    public static String getHost() {
        return HOST_IMAP;
    }

    /**
     * Devuelve el puerto IMAP con cifrado SSL/TLS.
     *
     * @return número de puerto IMAP.
     */
    public static int getPuerto() {
        return PUERTO_IMAP;
    }

    /**
     * Devuelve una copia de la contraseña almacenada en memoria para la sesión
     * actual.
     *
     * @return copia del arreglo de caracteres de la contraseña, o arreglo vacío
     * si no hay sesión.
     */
    public static synchronized char[] getPasswordSesion() {
        return passwordSesion.clone();
    }

    /**
     * Persiste el usuario y el remitente en las preferencias del sistema y
     * actualiza la contraseña activa en memoria.
     *
     * @param usuario dirección de correo de la cuenta IMAP.
     * @param remitente dirección del remitente a filtrar.
     * @param password contraseña o contraseña de aplicación para la sesión
     * actual.
     * @throws BackingStoreException si ocurre un error al escribir en las
     * preferencias.
     */
    public static synchronized void guardar(String usuario, String remitente, char[] password)
            throws BackingStoreException {
        PREFS.put(CLAVE_USUARIO, usuario == null ? "" : usuario.trim());
        PREFS.put(CLAVE_REMITENTE, remitente == null ? "" : remitente.trim());
        PREFS.flush();

        setPasswordSesion(password);
    }

    /**
     * Actualiza la contraseña en memoria sin modificar las preferencias
     * persistidas. Sobrescribe previamente el arreglo anterior para reducir su
     * exposición en memoria.
     *
     * @param password nueva contraseña de sesión, o {@code null} para dejarla
     * vacía.
     */
    public static synchronized void setPasswordSesion(char[] password) {
        Arrays.fill(passwordSesion, '\0');
        passwordSesion = (password == null) ? new char[0] : password.clone();
    }

    /**
     * Borra de memoria la contraseña de la sesión actual.
     */
    public static synchronized void olvidarPassword() {
        Arrays.fill(passwordSesion, '\0');
        passwordSesion = new char[0];
    }
}
