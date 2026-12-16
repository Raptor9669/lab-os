package com.labos.labconnect.signer

import org.slf4j.LoggerFactory
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.RenderingHints
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.image.BufferedImage
import java.time.Clock
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.WindowConstants

/**
 * The signing helper on the signatory's desktop (ADR-049): an icon in the tray that says how it
 * stands, and a window that asks for the token's PIN for each batch, showing who signs, how many
 * reports and the checksum to compare with the one Lab OS shows. Nothing is signed without the
 * PIN typed in that window, and the PIN is never kept.
 */
class DesktopApprover(
    private val clock: Clock,
    private val quit: () -> Unit,
) : Approver {
    private var tray: TrayIcon? = null
    private var status: MenuItem? = null

    /** Puts the icon in the tray, where the desktop has one. */
    fun show() {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
        if (!SystemTray.isSupported()) {
            log.info("This desktop has no tray: the helper's notices go to its log")
            return
        }
        SwingUtilities.invokeAndWait {
            val state = MenuItem("Starting").apply { isEnabled = false }
            val menu =
                PopupMenu().apply {
                    add(state)
                    addSeparator()
                    add(MenuItem("Quit").apply { addActionListener { quit() } })
                }
            val icon = TrayIcon(icon(), TITLE, menu).apply { isImageAutoSize = true }
            SystemTray.getSystemTray().add(icon)
            tray = icon
            status = state
        }
    }

    override fun tell(notice: Notice) {
        log.info("{}", notice.text)
        SwingUtilities.invokeLater {
            status?.label = notice.text.take(STATUS_LENGTH)
            tray?.toolTip = "$TITLE: ${notice.text}".take(STATUS_LENGTH)
            val type = if (notice.level == Notice.Level.WARNING) TrayIcon.MessageType.WARNING else TrayIcon.MessageType.INFO
            tray?.displayMessage(TITLE, notice.text, type)
        }
    }

    override fun approve(prompt: SignPrompt): Approval {
        val answer = CompletableFuture<Approval>()
        var window: JDialog? = null
        SwingUtilities.invokeAndWait { window = pinWindow(prompt, answer) }
        val left = Duration.between(clock.instant(), prompt.expiresAt)
        return try {
            answer.get(left.toMillis().coerceAtLeast(0), TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            Approval.TimedOut
        } finally {
            SwingUtilities.invokeLater { window?.dispose() }
        }
    }

    private fun pinWindow(
        prompt: SignPrompt,
        answer: CompletableFuture<Approval>,
    ): JDialog {
        // Not modal: the helper waits on the answer, not on the window, so the batch's expiry can close it.
        val dialog = JDialog(null as java.awt.Frame?, "Sign reports: $TITLE", false)
        val pin = JPasswordField(PIN_COLUMNS)
        val sign = JButton("Sign")
        val decline = JButton("Don't sign")
        sign.addActionListener {
            if (pin.password.isNotEmpty()) {
                answer.complete(Approval.Approved(pin.password))
                pin.text = ""
                dialog.dispose()
            }
        }
        decline.addActionListener {
            answer.complete(Approval.Declined)
            dialog.dispose()
        }
        dialog.defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        dialog.addWindowListener(
            object : java.awt.event.WindowAdapter() {
                override fun windowClosing(event: java.awt.event.WindowEvent) {
                    answer.complete(Approval.Declined)
                    dialog.dispose()
                }
            },
        )
        val lines =
            listOfNotNull(
                "Sign ${prompt.reports} ${if (prompt.reports == 1) "report" else "reports"} as ${prompt.signatory}",
                "with the certificate of ${prompt.certificate.subjectX500Principal.name}",
                "Before ${prompt.expiresAt.atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0)}",
            )
        val form = JPanel(GridBagLayout()).apply { border = BorderFactory.createEmptyBorder(MARGIN, MARGIN, MARGIN, MARGIN) }
        val place =
            GridBagConstraints().apply {
                gridx = 0
                anchor = GridBagConstraints.WEST
                insets = Insets(GAP, 0, GAP, 0)
            }
        lines.forEach { form.add(JLabel(it), place) }
        form.add(JLabel("Check this matches the code Lab OS shows:"), place)
        form.add(JLabel(prompt.checksum).apply { font = Font(Font.MONOSPACED, Font.BOLD, CHECKSUM_SIZE) }, place)
        prompt.retry?.let { form.add(JLabel(it).apply { foreground = Color(RED) }, place) }
        form.add(JLabel("Token PIN"), place)
        form.add(pin, place)
        val buttons =
            JPanel().apply {
                add(decline)
                add(sign)
            }
        dialog.contentPane.add(form, BorderLayout.CENTER)
        dialog.contentPane.add(buttons, BorderLayout.SOUTH)
        dialog.rootPane.defaultButton = sign
        dialog.pack()
        dialog.setLocationRelativeTo(null)
        dialog.isAlwaysOnTop = true
        dialog.isVisible = true
        pin.requestFocusInWindow()
        return dialog
    }

    /** A plain mark for the tray: a filled circle with a tick, drawn rather than shipped. */
    private fun icon(): BufferedImage {
        val image = BufferedImage(ICON_SIZE, ICON_SIZE, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            color = Color(TEAL)
            fillOval(0, 0, ICON_SIZE, ICON_SIZE)
            color = Color.WHITE
            stroke = java.awt.BasicStroke(STROKE)
            drawPolyline(TICK_X, TICK_Y, TICK_X.size)
            dispose()
        }
        return image
    }

    private companion object {
        const val TITLE = "Lab OS signing helper"
        const val STATUS_LENGTH = 120
        const val PIN_COLUMNS = 16
        const val MARGIN = 16
        const val GAP = 4
        const val CHECKSUM_SIZE = 22
        const val ICON_SIZE = 32
        const val STROKE = 3f
        const val TEAL = 0x0F766E
        const val RED = 0xB91C1C
        val TICK_X = intArrayOf(8, 14, 24)
        val TICK_Y = intArrayOf(17, 23, 10)
        val log = LoggerFactory.getLogger(DesktopApprover::class.java)
    }
}
