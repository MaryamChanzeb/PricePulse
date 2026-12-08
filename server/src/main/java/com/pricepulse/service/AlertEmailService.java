package com.pricepulse.service;

import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.PriceObservation;
import com.pricepulse.model.Product;
import com.pricepulse.model.User;
import com.pricepulse.model.Verdict;
import com.pricepulse.repository.DiscountVerdictRepository;
import com.pricepulse.repository.PriceObservationRepository;
import com.pricepulse.rules.PricePoint;
import com.pricepulse.rules.Prices;
import com.pricepulse.rules.RuleConfig;
import com.pricepulse.rules.SaleStory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.HtmlUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * E-mail copy of an alert: written when the alert is created (inside its transaction, so the product's prices can
 * be read), sent only after the database commit succeeded, in the background by EmailSender.
 * The e-mail has the product, store, current and claimed price, the 30-day lowest and highest price, the verdict
 * and links back to the dashboard. Text from shops (titles) is HTML-escaped.
 */
@Service
public class AlertEmailService {

    static final int SUMMARY_DAYS = 30;

    static final Duration TEST_INTERVAL = Duration.ofMinutes(1);
    private final Map<Long, Instant> lastTest = new ConcurrentHashMap<>();
    private final EmailSender sender;
    private final PriceObservationRepository observationRepository;
    private final DiscountVerdictRepository verdictRepository;
    private final RuleConfig rules;
    private final String appUrl;

    /** One product of the sale digest (SeenProductAlertService). */
    public record DigestItem(Product product, Verdict verdict, String detail) {
    }

    public AlertEmailService(EmailSender sender, PriceObservationRepository observationRepository,
                             DiscountVerdictRepository verdictRepository, RuleConfig rules,
                             @Value("${pricepulse.app-url:http://localhost:8080}") String appUrl) {
        this.sender = sender;
        this.observationRepository = observationRepository;
        this.verdictRepository = verdictRepository;
        this.rules = rules;
        this.appUrl = appUrl.replaceAll("/+$", "");
    }

    /**
     * Queues the e-mail copy of one alert (sent by SMTP, or written to the log in LOG mode).
     * Does nothing when the user has no address.
     * @param verdict the verdict to show, or null to show the product's latest verdict
     */
    public void send(User user, Product product, String subject, String alertText, Verdict verdict) {
        if (user.getEmail() == null || user.getEmail().isBlank()) {
            return;
        }
        queue(compose(user, product, subject, alertText, verdict));
    }

    /**
     * A sample e-mail so a shopper can check delivery from the Alerts view; sent now, not after a commit.
     * At most one per shopper per minute, so the button cannot be used to flood an inbox.
     */
    public boolean sendTest(Long userId, String to) {
        Instant now = Instant.now();
        Instant last = lastTest.get(userId);
        if (last != null && last.isAfter(now.minus(TEST_INTERVAL))) {
            throw new ValidationException("A test e-mail was just sent. Try again in a minute.");
        }
        lastTest.put(userId, now);
        String name = to.contains("@") ? to.substring(0, to.indexOf('@')) : to;
        String text = "Hello " + name + ",\n\nThis is a test alert from Price Pulse. Real alerts arrive from "
                + sender.from() + " when a watched product reaches your target price or its price history shows "
                + "whether the discount is a Genuine Deal or an Inflated Discount.\n\nYour alerts: " + appUrl
                + "/dashboard.html#alerts\n";
        String html = "<div style=\"font-family:Arial,sans-serif;color:#1F2937\"><h2 style=\"color:#0F5C54\">Price Pulse test alert</h2>"
                + "<p>Hello " + HtmlUtils.htmlEscape(name) + ",</p><p>This is a test alert. Real alerts arrive from <b>"
                + HtmlUtils.htmlEscape(sender.from()) + "</b> when a watched product reaches your target price or its "
                + "price history shows whether the discount is a <b>Genuine Deal</b> or an <b>Inflated Discount</b>.</p>"
                + "<p><a href=\"" + HtmlUtils.htmlEscape(appUrl) + "/dashboard.html#alerts\" style=\"color:#0F5C54\">Open your alerts</a></p></div>";
        return sender.send(new EmailMessage(to, "Price Pulse: test alert", text, html));
    }

    /** ONE e-mail about the sales on products the shopper only looked at (queued like an alert). */
    public void sendDigest(User user, List<DigestItem> items) {
        if (user.getEmail() != null && !user.getEmail().isBlank() && !items.isEmpty()) {
            queue(composeDigest(user, items));
        }
    }

    EmailMessage composeDigest(User user, List<DigestItem> items) {
        String why = "You get this e-mail, at most once a day, because Price Pulse tracked these products while you browsed.";
        String subject = items.size() == 1
                ? WatchlistService.verdictWords(items.get(0).verdict()) + " - " + items.get(0).product().getTitle()
                : items.size() + " products you looked at are on sale";
        StringBuilder text = new StringBuilder("Hello " + user.getName() + ",\n\nProducts you looked at are on sale now. "
                + "This is what their price history shows.\n");
        StringBuilder html = new StringBuilder("<div style=\"font-family:Segoe UI,Arial,sans-serif;max-width:560px;margin:auto;color:#1F2937\">"
                + "<div style=\"background:#0F5C54;color:#fff;padding:16px 20px;border-radius:12px 12px 0 0\">"
                + "<strong style=\"font-size:18px\">Price Pulse</strong></div>"
                + "<div style=\"border:1px solid #D1E7E3;border-top:0;padding:20px;border-radius:0 0 12px 12px\"><p>Hello "
                + escape(user.getName()) + ",</p><p>Products you looked at are on sale now. This is what their price history shows.</p>");
        for (DigestItem item : items) {
            String link = appUrl + "/product.html?id=" + item.product().getId();
            String words = WatchlistService.verdictWords(item.verdict());
            String store = item.product().getStore().getName();
            text.append('\n').append(item.product().getTitle()).append(" (").append(store).append(")\n").append(words)
                    .append(": ").append(item.detail()).append('\n').append(link).append('\n');
            html.append("<div style=\"border-top:1px solid #E5E7EB;padding:12px 0\"><strong>").append(escape(item.product().getTitle()))
                    .append("</strong><br><span style=\"color:#4B5563;font-size:13px\">").append(escape(store))
                    .append("</span><p style=\"margin:6px 0\"><b style=\"color:").append(verdictColour(item.verdict())).append("\">")
                    .append(escape(words)).append("</b>: ").append(escape(item.detail())).append("</p>")
                    .append(button(link, "See price history", "#F59E0B", "#1F2937")).append("</div>");
        }
        text.append('\n').append(why).append('\n');
        html.append("<p style=\"font-size:12px;color:#6B7280\">").append(why).append("</p></div></div>");
        return new EmailMessage(user.getEmail(), "Price Pulse: " + subject, text.toString(), html.toString());
    }

    private void queue(EmailMessage message) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    sender.sendAsync(message);
                }
            });
        } else {
            sender.sendAsync(message);
        }
    }

    EmailMessage compose(User user, Product product, String subject, String alertText, Verdict verdict) {
        List<PriceObservation> accepted = observationRepository
                .findByProductAndStatusOrderByObservedAtDesc(product, ObservationStatus.ACCEPTED); // newest first
        PriceObservation latest = accepted.isEmpty() ? null : accepted.get(0);
        Instant from = Instant.now().minus(Duration.ofDays(SUMMARY_DAYS));
        BigDecimal lowest = null;
        BigDecimal highest = null;
        for (PriceObservation each : accepted) {
            if (each.getObservedAt().isBefore(from)) {
                break;
            }
            lowest = lowest == null || each.getPrice().compareTo(lowest) < 0 ? each.getPrice() : lowest;
            highest = highest == null || each.getPrice().compareTo(highest) > 0 ? each.getPrice() : highest;
        }
        Verdict shown = verdict != null ? verdict : verdictRepository.findFirstByProductOrderByCreatedAtDesc(product)
                .map(saved -> saved.getVerdict()).orElse(Verdict.NOT_ENOUGH_DATA);

        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"Product", product.getTitle()});
        rows.add(new String[] {"Store", product.getStore().getName()});
        rows.add(new String[] {"Current price", latest == null ? "-" : Prices.rs(latest.getPrice())});
        if (latest != null && latest.getClaimedOriginalPrice() != null
                && latest.getClaimedOriginalPrice().compareTo(latest.getPrice()) > 0) {
            rows.add(new String[] {"Claimed original price", Prices.rs(latest.getClaimedOriginalPrice())});
        }
        if (lowest != null) {
            rows.add(new String[] {"Last " + SUMMARY_DAYS + " days", "lowest " + Prices.rs(lowest) + ", highest " + Prices.rs(highest)});
        }
        SaleStory.of(accepted.stream().map(PricePoint::from).toList(), rules).ifPresent(story -> {
            rows.add(new String[] {"Price before the sale", Prices.rs(story.earlierPrice())});
            if (story.peakPrice() != null) {
                rows.add(new String[] {"Raised before the sale to", Prices.rs(story.peakPrice())});
            }
            if (story.claimedPct() != null) {
                rows.add(new String[] {"Claimed discount", Prices.percentText(story.claimedPct())});
            }
            rows.add(new String[] {"What happened", story.summary()});
        });
        rows.add(new String[] {"Verdict", WatchlistService.verdictWords(shown)});

        String productLink = appUrl + "/product.html?id=" + product.getId();
        String watchlistLink = appUrl + "/dashboard.html#watchlist";
        String compareLink = appUrl + "/dashboard.html#compare";

        StringBuilder text = new StringBuilder();
        text.append("Hello ").append(user.getName()).append(",\n\n").append(alertText).append("\n\n");
        for (String[] row : rows) {
            text.append(row[0]).append(": ").append(row[1]).append('\n');
        }
        text.append("\nPrice history and verdict: ").append(productLink)
                .append("\nYour watchlist: ").append(watchlistLink)
                .append("\nCompare stores: ").append(compareLink)
                .append("\n\nYou get this e-mail because you watch this product on Price Pulse.\n");

        StringBuilder html = new StringBuilder();
        html.append("<div style=\"font-family:Segoe UI,Arial,sans-serif;max-width:560px;margin:auto;color:#1F2937\">")
                .append("<div style=\"background:#0F5C54;color:#fff;padding:16px 20px;border-radius:12px 12px 0 0\">")
                .append("<strong style=\"font-size:18px\">Price Pulse</strong></div>")
                .append("<div style=\"border:1px solid #D1E7E3;border-top:0;padding:20px;border-radius:0 0 12px 12px\">")
                .append("<p>Hello ").append(escape(user.getName())).append(",</p>")
                .append("<p style=\"font-size:16px\"><strong>").append(escape(alertText)).append("</strong></p>")
                .append("<table style=\"border-collapse:collapse;width:100%;font-size:14px\">");
        for (String[] row : rows) {
            boolean isVerdict = row[0].equals("Verdict");
            html.append("<tr><td style=\"padding:6px 8px;color:#4B5563;border-bottom:1px solid #E5E7EB\">")
                    .append(escape(row[0])).append("</td><td style=\"padding:6px 8px;border-bottom:1px solid #E5E7EB;")
                    .append(isVerdict ? "font-weight:700;color:" + verdictColour(shown) : "font-weight:600")
                    .append("\">").append(escape(row[1])).append("</td></tr>");
        }
        html.append("</table><p style=\"margin:20px 0 8px\">")
                .append(button(productLink, "See price history", "#F59E0B", "#1F2937"))
                .append(' ').append(button(watchlistLink, "Open watchlist", "#136F63", "#FFFFFF"))
                .append(' ').append(button(compareLink, "Compare stores", "#136F63", "#FFFFFF"))
                .append("</p><p style=\"font-size:12px;color:#6B7280\">You get this e-mail because you watch this product on Price Pulse.</p>")
                .append("</div></div>");

        return new EmailMessage(user.getEmail(), "Price Pulse: " + subject, text.toString(), html.toString());
    }

    private static String button(String link, String label, String background, String colour) {
        return "<a href=\"" + escape(link) + "\" style=\"display:inline-block;margin:4px 4px 0 0;padding:10px 16px;border-radius:999px;"
                + "background:" + background + ";color:" + colour + ";text-decoration:none;font-weight:600\">" + escape(label) + "</a>";
    }

    private static String verdictColour(Verdict verdict) {
        return switch (verdict) {
            case GENUINE -> "#166534";
            case INFLATED_ORIGINAL, PRICE_HIKE_BEFORE_SALE -> "#991B1B";
            case PERPETUAL_SALE -> "#92400E";
            case NOT_ENOUGH_DATA -> "#374151";
        };
    }

    private static String escape(String text) {
        return text == null ? "" : HtmlUtils.htmlEscape(text);
    }
}
