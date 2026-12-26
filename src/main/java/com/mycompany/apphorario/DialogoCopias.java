package com.mycompany.apphorario;

import com.mycompany.apphorario.ServicioCopiasSeguridad.InformacionCopia;
import com.mycompany.apphorario.ServicioCopiasSeguridad.InventarioCopias;
import java.awt.Cursor;
import java.awt.Frame;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.JFileChooser;
import javax.swing.JOptionPane;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;

/**
 * Diálogo modal para gestionar las copias de seguridad de la aplicación: listar
 * copias válidas, crear copias manuales, validar integridad, restaurar y
 * limpiar copias antiguas.
 */
public class DialogoCopias extends javax.swing.JDialog {

    private static final DateTimeFormatter FORMATO
            = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter FORMATO_NOMBRE
            = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss");
    private static final Locale LOCALE_ES = Locale.forLanguageTag("es-ES");

    private ServicioCopiasSeguridad servicio;
    private VentanaPrincipal principal;
    private List<InformacionCopia> copias = List.of();

    /**
     * Crea el diálogo vacío (usado por el diseñador de NetBeans).
     *
     * @param parent ventana padre.
     * @param modal {@code true} si el diálogo es modal.
     */
    public DialogoCopias(Frame parent, boolean modal) {
        super(parent, modal);
        initComponents();
    }

    /**
     * Crea el diálogo de copias vinculado a la ventana principal y al servicio
     * de copias, cargando el inventario inicial en segundo plano.
     *
     * @param principal ventana principal que se refrescará tras una
     * restauración.
     * @param servicio servicio encargado de las operaciones de copia y
     * restauración.
     */
    public DialogoCopias(VentanaPrincipal principal, ServicioCopiasSeguridad servicio) {
        this(principal, true);
        this.principal = principal;
        this.servicio = servicio;
        setLocationRelativeTo(principal);
        recargar();
    }

    private <T> void ejecutar(String mensaje, Callable<T> tarea, Consumer<T> alTerminar) {
        establecerOcupado(true, mensaje);
        new SwingWorker<T, Void>() {
            @Override
            protected T doInBackground() throws Exception {
                return tarea.call();
            }

            @Override
            protected void done() {
                establecerOcupado(false, " ");
                try {
                    alTerminar.accept(get());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ex) {
                    Throwable causa = ex.getCause();
                    String texto = (causa.getMessage() != null)
                            ? causa.getMessage()
                            : causa.getClass().getSimpleName();
                    JOptionPane.showMessageDialog(
                            DialogoCopias.this, texto, "Error en la copia", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void establecerOcupado(boolean ocupado, String mensaje) {
        btnCrear.setEnabled(!ocupado);
        btnRestaurar.setEnabled(!ocupado);
        btnValidar.setEnabled(!ocupado);
        btnLimpiar.setEnabled(!ocupado);
        btnCerrar.setEnabled(!ocupado);
        setDefaultCloseOperation(ocupado
                ? WindowConstants.DO_NOTHING_ON_CLOSE
                : WindowConstants.DISPOSE_ON_CLOSE);
        lblEstado.setText(mensaje);
        setCursor(Cursor.getPredefinedCursor(
                ocupado ? Cursor.WAIT_CURSOR : Cursor.DEFAULT_CURSOR));
    }

    private void recargar() {
        ejecutar("Revisando copias…", servicio::revisarCopias, (InventarioCopias inventario) -> {
            copias = inventario.validas();
            DefaultTableModel modelo = (DefaultTableModel) tablaCopias.getModel();
            modelo.setRowCount(0);
            for (InformacionCopia c : copias) {
                modelo.addRow(new Object[]{
                    c.fechaCreacion().format(FORMATO),
                    c.tipo(),
                    String.format(LOCALE_ES, "%.1f KB", c.tamanoBytes() / 1024.0),
                    c.versionAplicacion(),
                    c.incluyeFestivos() ? "Sí" : "No"
                });
            }
            if (!inventario.noVerificadas().isEmpty()) {
                lblEstado.setText(inventario.noVerificadas().size()
                        + " ZIP no verificables (no se tocan ni se borran).");
            }
        });
    }

    private InformacionCopia seleccionada() {
        int fila = tablaCopias.getSelectedRow();
        if (fila >= 0) {
            fila = tablaCopias.convertRowIndexToModel(fila);
        }
        if (fila < 0 || fila >= copias.size()) {
            JOptionPane.showMessageDialog(this, "Selecciona una copia de la lista.",
                    "Ninguna copia seleccionada", JOptionPane.WARNING_MESSAGE);
            return null;
        }
        return copias.get(fila);
    }

    private void crearManual() {
        JFileChooser fc = new JFileChooser();
        fc.setDialogTitle("Guardar copia de seguridad");
        fc.setFileFilter(new FileNameExtensionFilter("Copia ZIP (*.zip)", "zip"));
        Path carpeta = servicio.getDirectorioCopias();
        String nombre = "horarios_MANUAL_" + LocalDateTime.now().format(FORMATO_NOMBRE) + ".zip";
        fc.setSelectedFile(carpeta.resolve(nombre).toFile());
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Path elegido = fc.getSelectedFile().toPath();
        if (!elegido.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".zip")) {
            elegido = elegido.resolveSibling(elegido.getFileName() + ".zip");
        }
        final Path destino = elegido;
        ejecutar("Creando copia…",
                () -> servicio.crearCopia(destino, ServicioCopiasSeguridad.TipoCopia.MANUAL),
                ruta -> {
                    JOptionPane.showMessageDialog(this, "Copia creada:\n" + ruta,
                            "Copia creada", JOptionPane.INFORMATION_MESSAGE);
                    recargar();
                });
    }

    private void validar() {
        InformacionCopia c = seleccionada();
        if (c == null) {
            return;
        }
        ejecutar("Validando…", () -> servicio.validarCopia(c.archivo()), ok
                -> JOptionPane.showMessageDialog(this,
                        ok ? "La copia es válida." : "La copia NO supera la validación.",
                        "Validación",
                        ok ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.ERROR_MESSAGE));
    }

    private void restaurar() {
        InformacionCopia c = seleccionada();
        if (c == null) {
            return;
        }
        int r = JOptionPane.showConfirmDialog(this,
                "Se sustituirán TODOS los horarios y festivos actuales por los de la copia del "
                + c.fechaCreacion().format(FORMATO) + ".\n"
                + "Antes se guardará una copia PRE_RESTAURACION para poder deshacerlo.\n¿Continuar?",
                "Confirmar restauración", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (r != JOptionPane.YES_OPTION) {
            return;
        }
        ejecutar("Restaurando…", () -> servicio.restaurarCopia(c.archivo()), previa -> {
            principal.refrescarTrasRestaurar();
            JOptionPane.showMessageDialog(this,
                    "Restauración completada.\nPara deshacerla, restaura:\n" + previa,
                    "Restaurado", JOptionPane.INFORMATION_MESSAGE);
            recargar();
        });
    }

    private void limpiar() {
        ejecutar("Calculando sobrantes…", servicio::previsualizarLimpieza, sobrantes -> {
            if (sobrantes.isEmpty()) {
                JOptionPane.showMessageDialog(this, "No hay copias antiguas que borrar.");
                return;
            }
            int r = JOptionPane.showConfirmDialog(this,
                    "Se borrarán " + sobrantes.size() + " copias antiguas. ¿Continuar?",
                    "Limpiar copias", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (r != JOptionPane.YES_OPTION) {
                return;
            }
            ejecutar("Borrando…", () -> servicio.eliminarCopiasAntiguas(sobrantes), borradas -> {
                JOptionPane.showMessageDialog(this, borradas.size() + " copias eliminadas.");
                recargar();
            });
        });
    }

    /**
     * This method is called from within the constructor to initialize the form.
     * WARNING: Do NOT modify this code. The content of this method is always
     * regenerated by the Form Editor.
     */
    @SuppressWarnings("unchecked")
    // <editor-fold defaultstate="collapsed" desc="Generated Code">//GEN-BEGIN:initComponents
    private void initComponents() {

        jPanel1 = new javax.swing.JPanel();
        btnCrear = new javax.swing.JButton();
        btnRestaurar = new javax.swing.JButton();
        btnValidar = new javax.swing.JButton();
        btnLimpiar = new javax.swing.JButton();
        jPanel2 = new javax.swing.JPanel();
        btnCerrar = new javax.swing.JButton();
        lblEstado = new javax.swing.JLabel();
        jPanel3 = new javax.swing.JPanel();
        lblTitulo = new javax.swing.JLabel();
        jScrollPanel = new javax.swing.JScrollPane();
        tablaCopias = new javax.swing.JTable();

        setDefaultCloseOperation(javax.swing.WindowConstants.DISPOSE_ON_CLOSE);

        btnCrear.setText("Crear Copia…");
        btnCrear.addActionListener(this::btnCrearActionPerformed);

        btnRestaurar.setText("Restaurar");
        btnRestaurar.addActionListener(this::btnRestaurarActionPerformed);

        btnValidar.setText("Validar");
        btnValidar.addActionListener(this::btnValidarActionPerformed);

        btnLimpiar.setText("Limpiar Antiguas");
        btnLimpiar.addActionListener(this::btnLimpiarActionPerformed);

        javax.swing.GroupLayout jPanel1Layout = new javax.swing.GroupLayout(jPanel1);
        jPanel1.setLayout(jPanel1Layout);
        jPanel1Layout.setHorizontalGroup(
            jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(jPanel1Layout.createSequentialGroup()
                .addGap(24, 24, 24)
                .addComponent(btnCrear, javax.swing.GroupLayout.PREFERRED_SIZE, 120, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addGap(18, 18, 18)
                .addComponent(btnRestaurar, javax.swing.GroupLayout.PREFERRED_SIZE, 120, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addGap(18, 18, 18)
                .addComponent(btnValidar, javax.swing.GroupLayout.PREFERRED_SIZE, 120, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addGap(18, 18, 18)
                .addComponent(btnLimpiar)
                .addContainerGap(25, Short.MAX_VALUE))
        );

        jPanel1Layout.linkSize(javax.swing.SwingConstants.HORIZONTAL, new java.awt.Component[] {btnCrear, btnLimpiar, btnRestaurar, btnValidar});

        jPanel1Layout.setVerticalGroup(
            jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(jPanel1Layout.createSequentialGroup()
                .addGap(16, 16, 16)
                .addGroup(jPanel1Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
                    .addComponent(btnCrear)
                    .addComponent(btnRestaurar)
                    .addComponent(btnValidar)
                    .addComponent(btnLimpiar))
                .addContainerGap(14, Short.MAX_VALUE))
        );

        jPanel1Layout.linkSize(javax.swing.SwingConstants.VERTICAL, new java.awt.Component[] {btnCrear, btnLimpiar, btnRestaurar, btnValidar});

        btnCerrar.setText("Cerrar");
        btnCerrar.addActionListener(this::btnCerrarActionPerformed);

        lblEstado.setText("         ");

        javax.swing.GroupLayout jPanel2Layout = new javax.swing.GroupLayout(jPanel2);
        jPanel2.setLayout(jPanel2Layout);
        jPanel2Layout.setHorizontalGroup(
            jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, jPanel2Layout.createSequentialGroup()
                .addGap(58, 58, 58)
                .addComponent(lblEstado, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
                .addGap(18, 18, 18)
                .addComponent(btnCerrar, javax.swing.GroupLayout.PREFERRED_SIZE, 118, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addGap(30, 30, 30))
        );
        jPanel2Layout.setVerticalGroup(
            jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(jPanel2Layout.createSequentialGroup()
                .addContainerGap()
                .addGroup(jPanel2Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.BASELINE)
                    .addComponent(btnCerrar)
                    .addComponent(lblEstado, javax.swing.GroupLayout.PREFERRED_SIZE, 23, javax.swing.GroupLayout.PREFERRED_SIZE))
                .addContainerGap(javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE))
        );

        jPanel3.setBorder(javax.swing.BorderFactory.createTitledBorder(""));

        lblTitulo.setHorizontalAlignment(javax.swing.SwingConstants.CENTER);
        lblTitulo.setText("Gestión de copias de seguridad");
        lblTitulo.setHorizontalTextPosition(javax.swing.SwingConstants.CENTER);

        javax.swing.GroupLayout jPanel3Layout = new javax.swing.GroupLayout(jPanel3);
        jPanel3.setLayout(jPanel3Layout);
        jPanel3Layout.setHorizontalGroup(
            jPanel3Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(jPanel3Layout.createSequentialGroup()
                .addContainerGap()
                .addComponent(lblTitulo, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
                .addContainerGap())
        );
        jPanel3Layout.setVerticalGroup(
            jPanel3Layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(javax.swing.GroupLayout.Alignment.TRAILING, jPanel3Layout.createSequentialGroup()
                .addContainerGap(javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
                .addComponent(lblTitulo)
                .addGap(35, 35, 35))
        );

        tablaCopias.setModel(new javax.swing.table.DefaultTableModel(
            new Object [][] {

            },
            new String [] {
                "Fecha", "Tipo", "Tamaño", "Versión", "Festivos"
            }
        ) {
            boolean[] canEdit = new boolean [] {
                false, false, false, false, false
            };

            public boolean isCellEditable(int rowIndex, int columnIndex) {
                return canEdit [columnIndex];
            }
        });
        tablaCopias.setRowHeight(24);
        tablaCopias.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        jScrollPanel.setViewportView(tablaCopias);

        javax.swing.GroupLayout layout = new javax.swing.GroupLayout(getContentPane());
        getContentPane().setLayout(layout);
        layout.setHorizontalGroup(
            layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(layout.createSequentialGroup()
                .addGroup(layout.createParallelGroup(javax.swing.GroupLayout.Alignment.TRAILING)
                    .addComponent(jScrollPanel, javax.swing.GroupLayout.Alignment.LEADING)
                    .addComponent(jPanel3, javax.swing.GroupLayout.Alignment.LEADING, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
                    .addComponent(jPanel1, javax.swing.GroupLayout.Alignment.LEADING, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE)
                    .addComponent(jPanel2, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, Short.MAX_VALUE))
                .addGap(0, 0, 0))
        );
        layout.setVerticalGroup(
            layout.createParallelGroup(javax.swing.GroupLayout.Alignment.LEADING)
            .addGroup(layout.createSequentialGroup()
                .addComponent(jPanel3, javax.swing.GroupLayout.PREFERRED_SIZE, 36, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(jPanel1, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.RELATED)
                .addComponent(jScrollPanel, javax.swing.GroupLayout.DEFAULT_SIZE, 296, Short.MAX_VALUE)
                .addPreferredGap(javax.swing.LayoutStyle.ComponentPlacement.UNRELATED)
                .addComponent(jPanel2, javax.swing.GroupLayout.PREFERRED_SIZE, javax.swing.GroupLayout.DEFAULT_SIZE, javax.swing.GroupLayout.PREFERRED_SIZE)
                .addContainerGap())
        );

        pack();
    }// </editor-fold>//GEN-END:initComponents

    private void btnRestaurarActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnRestaurarActionPerformed
        restaurar();
    }//GEN-LAST:event_btnRestaurarActionPerformed

    private void btnCrearActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnCrearActionPerformed
        crearManual();
    }//GEN-LAST:event_btnCrearActionPerformed

    private void btnValidarActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnValidarActionPerformed
        validar();
    }//GEN-LAST:event_btnValidarActionPerformed

    private void btnLimpiarActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnLimpiarActionPerformed
        limpiar();
    }//GEN-LAST:event_btnLimpiarActionPerformed

    private void btnCerrarActionPerformed(java.awt.event.ActionEvent evt) {//GEN-FIRST:event_btnCerrarActionPerformed
        dispose();
    }//GEN-LAST:event_btnCerrarActionPerformed


    // Variables declaration - do not modify//GEN-BEGIN:variables
    private javax.swing.JButton btnCerrar;
    private javax.swing.JButton btnCrear;
    private javax.swing.JButton btnLimpiar;
    private javax.swing.JButton btnRestaurar;
    private javax.swing.JButton btnValidar;
    private javax.swing.JPanel jPanel1;
    private javax.swing.JPanel jPanel2;
    private javax.swing.JPanel jPanel3;
    private javax.swing.JScrollPane jScrollPanel;
    private javax.swing.JLabel lblEstado;
    private javax.swing.JLabel lblTitulo;
    private javax.swing.JTable tablaCopias;
    // End of variables declaration//GEN-END:variables
}
