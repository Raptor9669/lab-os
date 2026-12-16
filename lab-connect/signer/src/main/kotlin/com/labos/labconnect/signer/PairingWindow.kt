package com.labos.labconnect.signer

import java.awt.BorderLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.CompletableFuture
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JDialog
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.SwingUtilities
import javax.swing.WindowConstants

/**
 * The window that pairs the helper the first time it runs (REQ-CONN-008): the signatory gives the
 * lab's Lab OS address and lab ID, the helper shows the one-time code to enter on Lab OS's signing
 * helper page, and closes once they have.
 */
class PairingWindow(
    private val pairing: Pairing,
) {
    /** Pairs, or gives null when the signatory closes the window first. */
    fun pair(): HelperSettings? {
        val done = CompletableFuture<HelperSettings?>()
        SwingUtilities.invokeAndWait { open(done) }
        return done.join()
    }

    private fun open(done: CompletableFuture<HelperSettings?>) {
        val dialog = JDialog(null as java.awt.Frame?, "Pair: Lab OS signing helper", false)
        val server = JTextField("https://", FIELD_COLUMNS)
        val lab = JTextField(FIELD_COLUMNS)
        val start = JButton("Get a code")
        val code = JLabel(" ").apply { font = Font(Font.MONOSPACED, Font.BOLD, CODE_SIZE) }
        val message = JLabel(" ")
        dialog.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        dialog.addWindowListener(
            object : java.awt.event.WindowAdapter() {
                override fun windowClosed(event: java.awt.event.WindowEvent) {
                    done.complete(null)
                }
            },
        )
        start.addActionListener {
            val address = address(server.text)
            if (address == null || lab.text.isBlank()) {
                message.text = "Give Lab OS's address, such as https://app.example.in, and your lab ID"
                return@addActionListener
            }
            start.isEnabled = false
            message.text = "Asking Lab OS for a code…"
            Thread.ofPlatform().name("lab-connect-pairing").daemon().start {
                try {
                    val started = pairing.start(address, lab.text)
                    SwingUtilities.invokeLater {
                        code.text = started.code
                        message.text = "On Lab OS, open Signing helper and enter this code. It works for 10 minutes."
                    }
                    val settings = pairing.await(started) { done.isDone }
                    done.complete(settings)
                    SwingUtilities.invokeLater { dialog.dispose() }
                } catch (failure: PairingFailed) {
                    SwingUtilities.invokeLater {
                        message.text = failure.message
                        code.text = " "
                        start.isEnabled = true
                    }
                }
            }
        }
        val form = JPanel(GridBagLayout()).apply { border = BorderFactory.createEmptyBorder(MARGIN, MARGIN, MARGIN, MARGIN) }
        val place =
            GridBagConstraints().apply {
                gridx = 0
                anchor = GridBagConstraints.WEST
                insets = Insets(GAP, 0, GAP, 0)
            }
        form.add(JLabel("Lab OS address"), place)
        form.add(server, place)
        form.add(JLabel("Lab ID"), place)
        form.add(lab, place)
        form.add(start, place)
        form.add(code, place)
        form.add(message, place)
        dialog.contentPane.add(form, BorderLayout.CENTER)
        dialog.pack()
        dialog.setLocationRelativeTo(null)
        dialog.isVisible = true
    }

    private fun address(text: String): URI? =
        try {
            URI(text.trim().trimEnd('/')).takeIf { it.isAbsolute && it.host != null }
        } catch (_: URISyntaxException) {
            null
        }

    private companion object {
        const val FIELD_COLUMNS = 28
        const val CODE_SIZE = 26
        const val MARGIN = 16
        const val GAP = 4
    }
}
