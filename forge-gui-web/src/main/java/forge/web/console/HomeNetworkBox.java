package forge.web.console;

import forge.gui.FThreads;
import forge.web.ServerControl;
import forge.web.lab.QrCode;

import java.awt.Component;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Supplier;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.UIManager;

/** Ours, not Forge's. The window's home network setting, with the address to open on a tablet and a code its camera can read. */
final class HomeNetworkBox extends JPanel {
    private static final int WIDTH = 480;
    private static final int CODE_SCALE = 4;
    private final Supplier<ServerControl> service;
    private final Runnable refit;
    private final JCheckBox allow = new JCheckBox("Let devices on my home network play, such as an iPad", ServerControl.homeNetwork());
    private final JPanel details = new JPanel();
    private final JTextArea about = ConsoleWidgets.wrapped("", UIManager.getColor("Label.foreground"), WIDTH);
    private final JComboBox<Link> links = new JComboBox<>();
    private final JButton copy = ConsoleWidgets.copyButton("Copy full link", () -> links.getSelectedItem() instanceof Link l ? l.url() : "");
    private final JLabel code = new JLabel();
    private final JPanel address = ConsoleWidgets.row(links, Box.createHorizontalStrut(8), copy, Box.createHorizontalGlue());
    private List<String> shown;

    /** A link, listed by its address alone. The token after it is too long to read or type. */
    private record Link(String url) {
        @Override
        public String toString() {
            return url.substring(0, url.indexOf("/?"));
        }
    }

    HomeNetworkBox(final Supplier<ServerControl> service, final Runnable refit) {
        this.service = service;
        this.refit = refit;
        setLayout(new BoxLayout(this, BoxLayout.PAGE_AXIS));
        details.setLayout(new BoxLayout(details, BoxLayout.PAGE_AXIS));
        for (final Component part : new Component[]{about, Box.createVerticalStrut(6), address, code}) {
            if (part instanceof JComponent c) {
                c.setAlignmentX(0f);
            }
            details.add(part);
        }
        links.setMaximumSize(links.getPreferredSize());
        links.addActionListener(e -> showCode());
        allow.setEnabled(false);
        allow.addActionListener(e -> {
            final boolean on = allow.isSelected();
            allow.setEnabled(false);
            // Off the event thread, because looking up this computer's addresses takes time
            FThreads.invokeInBackgroundThread(() -> service.get().homeNetwork(on));
        });
        allow.setAlignmentX(0f);
        details.setAlignmentX(0f);
        details.setVisible(false);
        add(allow);
        add(details);
    }

    /** Called once a second, because the address changes when the laptop joins another network. */
    void update(final boolean up) {
        allow.setEnabled(up);
        final boolean on = up && ServerControl.homeNetwork();
        final List<String> now = on ? service.get().homeUrls() : null;
        if (now == null ? shown == null : now.equals(shown)) {
            return;
        }
        shown = now;
        details.setVisible(on);
        if (on) {
            ConsoleWidgets.reword(about, now.isEmpty()
                    ? "This computer is not on a home network yet. Connect it to your Wi-Fi and the address will appear here."
                    : "Point the iPad's camera at the code and tap the link. The iPad must be on the same Wi-Fi. "
                    + "If Windows asks about Java, allow it on private networks only. "
                    + "The code holds the key to your game, so only share it with people you trust. Keep this window open and the laptop awake.", WIDTH);
            links.removeAllItems();
            now.forEach(url -> links.addItem(new Link(url)));
            links.setMaximumSize(links.getPreferredSize());
            address.setVisible(!now.isEmpty());
            showCode();
        }
        refit.run();
    }

    private void showCode() {
        final BufferedImage drawn = links.getSelectedItem() instanceof Link l ? QrCode.image(l.url(), CODE_SCALE) : null;
        code.setIcon(drawn == null ? null : new ImageIcon(drawn));
        code.getAccessibleContext().setAccessibleName("Code that opens the game on an iPad");
        code.setVisible(drawn != null);
    }
}
