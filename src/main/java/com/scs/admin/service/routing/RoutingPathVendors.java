package com.scs.admin.service.routing;

import com.scs.admin.entities.routing.RoutingProductVendor;
import com.scs.admin.entities.vendor.Vendors;
import com.scs.admin.repositories.routing.RoutingProductVendorRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

/**
 * For products whose code is written for one vendor (bill payment: the A2Z flow and the Bill Avenue flow), the
 * vendor must match the flow. Routing decides which flow (screen) a retailer gets; these helpers make the flow use
 * its own vendor. When routing is not involved they return the default vendor unchanged.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoutingPathVendors {

    public static final List<String> A2Z = List.of("a2z", "atoz", "suvidha");
    public static final List<String> BILL_AVENUE = List.of("avenue");

    private final RoutingProductVendorRepository linkRepository;
    private final RoutingVendorChooser chooser;

    /** The result for a payment: use the default vendor, use this vendor (routed), or refuse with a message. */
    public record PathChoice(boolean useDefault, Vendors vendor, RoutingVendorChooser.Choice routing, String refusal) {
        public boolean refused() {
            return refusal != null;
        }
    }

    public static boolean matches(Vendors v, List<String> keywords) {
        if (v == null || v.getVendorName() == null) {
            return false;
        }
        String name = v.getVendorName().toLowerCase(Locale.ROOT).replace(" ", "");
        return keywords.stream().anyMatch(name::contains);
    }

    /**
     * The vendor a lookup in this flow (biller list, fetch bill, status) should use. The default vendor when it
     * belongs to this flow (as today); otherwise the active vendor of this flow linked to the sub-product in the
     * routing page; otherwise the default vendor unchanged.
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Vendors forLookup(String subProductId, Vendors defaultVendor, List<String> keywords) {
        if (matches(defaultVendor, keywords)) {
            return defaultVendor;
        }
        try {
            for (RoutingProductVendor l : linkRepository.findAllWithDetails(subProductId)) {
                Vendors v = l.getVendor();
                if (Boolean.TRUE.equals(l.getEnabled()) && Boolean.TRUE.equals(v.getActive()) && matches(v, keywords)) {
                    log.info("[ROUTING] {} flow for subProduct={} uses {}", keywords.get(0), subProductId, v.getVendorName());
                    return v;
                }
            }
        } catch (Exception e) {
            log.error("[ROUTING] Could not find the flow vendor for subProduct={}: {}", subProductId, e.getMessage());
        }
        return defaultVendor;
    }

    /**
     * For flows that must keep one specific vendor (AEPS: the vendor the retailer is onboarded with; DMT transfer:
     * the vendor chosen when the OTP was sent). Routing does not apply → use the default (unchanged). Routing
     * applies → allowed only when that vendor is in the routing and can take this amount within its limits;
     * otherwise refused before any money moves with {@code refusalIfMissing}.
     */
    public PathChoice forPaymentWithVendor(String subProductId, String accountId, BigDecimal amount,
                                           Vendors requiredVendor, String refusalIfMissing) {
        RoutingVendorChooser.Choice c = chooser.choose(subProductId, accountId, amount);
        if (c.useDefault()) {
            return new PathChoice(true, null, c, null);
        }
        if (c.refused()) {
            return new PathChoice(false, null, c, c.refusal());
        }
        if (requiredVendor != null) {
            for (Vendors v : c.vendors()) {
                if (v.getId() != null && v.getId().equals(requiredVendor.getId())) {
                    return new PathChoice(false, v, c.withVendor(v), null);
                }
            }
        }
        log.warn("[ROUTING] Account {} needs vendor {} for subProduct={}, but its routing cannot use it now",
                accountId, requiredVendor == null ? null : requiredVendor.getVendorName(), subProductId);
        return new PathChoice(false, null, c, refusalIfMissing);
    }

    /**
     * The vendor for a payment in this flow. Routing does not apply → use the default (unchanged). Routing applies →
     * the routing vendor of this flow if it can take the payment (amount, limits), else refuse before any debit.
     */
    public PathChoice forPayment(String subProductId, String accountId, BigDecimal amount, List<String> keywords) {
        RoutingVendorChooser.Choice c = chooser.choose(subProductId, accountId, amount);
        if (c.useDefault()) {
            return new PathChoice(true, null, c, null);
        }
        if (c.refused()) {
            return new PathChoice(false, null, c, c.refusal());
        }
        for (Vendors v : c.vendors()) {
            if (matches(v, keywords)) {
                return new PathChoice(false, v, c.withVendor(v), null);
            }
        }
        log.warn("[ROUTING] Account {} paid through the {} flow, but its routing has no usable vendor for it",
                accountId, keywords.get(0));
        return new PathChoice(false, null, c,
                "This bill payment option is not available right now. Please log in again and retry.");
    }
}
