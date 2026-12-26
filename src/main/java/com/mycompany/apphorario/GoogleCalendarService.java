package com.mycompany.apphorario;

import com.google.api.client.auth.oauth2.Credential;
import com.google.api.client.extensions.java6.auth.oauth2.AuthorizationCodeInstalledApp;
import com.google.api.client.extensions.jetty.auth.oauth2.LocalServerReceiver;
import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeFlow;
import com.google.api.client.googleapis.auth.oauth2.GoogleClientSecrets;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.googleapis.json.GoogleJsonResponseException;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.JsonFactory;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.util.DateTime;
import com.google.api.client.util.store.FileDataStoreFactory;
import com.google.api.services.calendar.Calendar;
import com.google.api.services.calendar.CalendarScopes;
import com.google.api.services.calendar.model.CalendarList;
import com.google.api.services.calendar.model.CalendarListEntry;
import com.google.api.services.calendar.model.Event;
import com.google.api.services.calendar.model.EventDateTime;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Gestiona la autenticación OAuth 2.0 y la sincronización idempotente de turnos
 * de trabajo con un calendario dedicado en Google Calendar.
 */
public final class GoogleCalendarService {

    private static final String APPLICATION_NAME = "Gestor Horarios Primark";
    private static final String NOMBRE_CALENDARIO_TURNOS = "Turnos Primark (app)";
    private static final String ZONA_POR_DEFECTO = "Europe/Madrid";
    private static final String TOKENS_DIRECTORY_PATH = "tokens";
    private static final int PUERTO_OAUTH_LOCAL = 8888;
    private static final JsonFactory JSON_FACTORY = GsonFactory.getDefaultInstance();
    private static final List<String> SCOPES = Collections.singletonList(CalendarScopes.CALENDAR);

    private static String rutaCredencialesJson = "credentials.json";
    private static String idCalendarioTrabajo = null;

    /**
     * Resultado posible al sincronizar un turno individual con Google Calendar.
     */
    public enum ResultadoSync {
        /** El evento no existía y se ha creado nuevo. */
        CREADO,
        /** El evento existía con datos distintos y se ha actualizado. */
        ACTUALIZADO,
        /** El evento ya coincidía exactamente con el turno local. */
        SIN_CAMBIOS
    }

    private GoogleCalendarService() {
    }

    /**
     * Establece la ruta al archivo {@code credentials.json} descargado desde
     * Google Cloud Console.
     *
     * @param ruta ruta local al archivo de credenciales OAuth.
     */
    public static void setRutaCredencialesJson(String ruta) {
        rutaCredencialesJson = ruta;
    }

    /**
     * Crea y devuelve un cliente autenticado del servicio de Google Calendar.
     *
     * @return cliente {@link Calendar} listo para realizar peticiones a la API.
     * @throws Exception si falla la carga de credenciales, el transporte HTTP o el flujo OAuth.
     */
    public static Calendar obtenerServicioCalendario() throws Exception {
        final NetHttpTransport httpTransport = GoogleNetHttpTransport.newTrustedTransport();
        Credential credential = obtenerCredenciales(httpTransport);

        return new Calendar.Builder(httpTransport, JSON_FACTORY, credential)
                .setApplicationName(APPLICATION_NAME)
                .build();
    }

    /**
     * Obtiene el identificador del calendario dedicado a los turnos de la
     * aplicación, creándolo automáticamente si todavía no existe en la cuenta.
     *
     * @param servicio cliente autenticado de Google Calendar.
     * @return identificador del calendario en Google Calendar.
     * @throws Exception si falla la consulta o creación del calendario.
     */
    public static String obtenerCalendarioDeTurnos(Calendar servicio) throws Exception {
        return obtenerOCrearCalendario(servicio, NOMBRE_CALENDARIO_TURNOS);
    }

    /**
     * Sincroniza un turno de trabajo con Google Calendar de forma idempotente:
     * crea el evento si no existe, lo actualiza si ha cambiado o lo omite si ya
     * coincide.
     *
     * @param servicio cliente autenticado de Google Calendar.
     * @param calendarId identificador del calendario destino.
     * @param turno turno laboral exportable.
     * @return resultado de la sincronización ({@link ResultadoSync}).
     * @throws IllegalArgumentException si el turno no tiene un horario exportable válido.
     * @throws IllegalStateException si el evento fue eliminado manualmente en Google Calendar.
     * @throws Exception si ocurre un error de red o de la API de Google.
     */
    public static ResultadoSync sincronizarTurno(Calendar servicio, String calendarId, RegistroTurno turno)
            throws Exception {
        String titulo = "Primark - " + turno.getEntradaEfectiva()
                + " a " + turno.getSalidaEfectiva();

        Event deseado = construirEvento(turno, titulo);
        String id = idGoogleDelTurno(turno);

        Event actual;
        try {
            actual = servicio.events().get(calendarId, id).execute();
        } catch (GoogleJsonResponseException e) {
            if (e.getStatusCode() != 404) {
                throw e;
            }
            deseado.setId(id);
            servicio.events().insert(calendarId, deseado).execute();
            return ResultadoSync.CREADO;
        }

        if ("cancelled".equals(actual.getStatus())) {
            throw new IllegalStateException(
                    "El evento del " + turno.getFecha()
                    + " está eliminado en Google. Revisa ese día antes de continuar.");
        }

        boolean coincide = Objects.equals(actual.getSummary(), deseado.getSummary())
                && Objects.equals(actual.getDescription(), deseado.getDescription())
                && mismoInstante(actual.getStart(), deseado.getStart())
                && mismoInstante(actual.getEnd(), deseado.getEnd());

        if (coincide) {
            return ResultadoSync.SIN_CAMBIOS;
        }

        Calendar.Events.Patch peticion = servicio.events().patch(calendarId, id, deseado);
        peticion.getRequestHeaders().setIfMatch(actual.getEtag());
        peticion.execute();

        return ResultadoSync.ACTUALIZADO;
    }

    private static Credential obtenerCredenciales(final NetHttpTransport httpTransport) throws Exception {
        GoogleClientSecrets clientSecrets;
        try (InputStreamReader reader = new InputStreamReader(
                new FileInputStream(rutaCredencialesJson), StandardCharsets.UTF_8)) {
            clientSecrets = GoogleClientSecrets.load(JSON_FACTORY, reader);
        }

        GoogleAuthorizationCodeFlow flow = new GoogleAuthorizationCodeFlow.Builder(
                httpTransport, JSON_FACTORY, clientSecrets, SCOPES)
                .setDataStoreFactory(new FileDataStoreFactory(new File(TOKENS_DIRECTORY_PATH)))
                .setAccessType("offline")
                .build();

        LocalServerReceiver receiver = new LocalServerReceiver.Builder()
                .setPort(PUERTO_OAUTH_LOCAL)
                .build();
        return new AuthorizationCodeInstalledApp(flow, receiver).authorize("user");
    }

    private static String obtenerOCrearCalendario(Calendar servicio, String nombreCalendarioBuscado)
            throws Exception {
        if (idCalendarioTrabajo != null) {
            return idCalendarioTrabajo;
        }

        String pageToken = null;
        do {
            CalendarList calendarList = servicio.calendarList().list().setPageToken(pageToken).execute();
            List<CalendarListEntry> items = calendarList.getItems();
            if (items != null) {
                for (CalendarListEntry entry : items) {
                    if (nombreCalendarioBuscado.equalsIgnoreCase(entry.getSummary())) {
                        idCalendarioTrabajo = entry.getId();
                        return idCalendarioTrabajo;
                    }
                }
            }
            pageToken = calendarList.getNextPageToken();
        } while (pageToken != null);

        com.google.api.services.calendar.model.Calendar nuevoCalendario =
                new com.google.api.services.calendar.model.Calendar();
        nuevoCalendario.setSummary(nombreCalendarioBuscado);
        nuevoCalendario.setTimeZone(ZONA_POR_DEFECTO);

        com.google.api.services.calendar.model.Calendar calendarioCreado =
                servicio.calendars().insert(nuevoCalendario).execute();

        idCalendarioTrabajo = calendarioCreado.getId();
        return idCalendarioTrabajo;
    }

    private static Event construirEvento(RegistroTurno turno, String tituloEvento) {
        if (turno == null
                || turno.getFecha() == null
                || !"NORMAL".equals(turno.getTipoDia())
                || turno.getEntradaEfectiva() == null
                || turno.getSalidaEfectiva() == null
                || turno.calcularHorasEfectivas() <= 0) {
            throw new IllegalArgumentException("El turno no contiene un horario exportable.");
        }

        LocalDateTime inicio = turno.getFecha().atTime(turno.getEntradaEfectiva());
        LocalDateTime fin = turno.getFecha().atTime(turno.getSalidaEfectiva());
        if (fin.isBefore(inicio)) {
            fin = fin.plusDays(1);
        }

        ZoneId zona = ZoneId.systemDefault();
        DateTime inicioDateTime = new DateTime(Date.from(inicio.atZone(zona).toInstant()));
        DateTime finDateTime = new DateTime(Date.from(fin.atZone(zona).toInstant()));

        return new Event()
                .setSummary(tituloEvento)
                .setDescription("Turno de trabajo en Primark.\nDescanso: "
                        + turno.calcularDescansoEfectivo() + " min.")
                .setStart(new EventDateTime().setDateTime(inicioDateTime).setTimeZone(zona.getId()))
                .setEnd(new EventDateTime().setDateTime(finDateTime).setTimeZone(zona.getId()));
    }

    private static String idGoogleDelTurno(RegistroTurno turno) {
        String clave = "apphorario:turno:v1:" + turno.getEmpleadoId() + ":" + turno.getFecha();
        return UUID.nameUUIDFromBytes(clave.getBytes(StandardCharsets.UTF_8))
                .toString()
                .replace("-", "");
    }

    private static boolean mismoInstante(EventDateTime a, EventDateTime b) {
        return a != null && b != null
                && a.getDateTime() != null && b.getDateTime() != null
                && a.getDateTime().getValue() == b.getDateTime().getValue();
    }
}