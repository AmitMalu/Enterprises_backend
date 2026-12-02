package com.scs.admin.service.routing;

import com.scs.admin.entities.routing.RoutingAttempt;
import com.scs.admin.repositories.routing.RoutingAttemptRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Saves each routed vendor try in routing_attempts. Every write runs in its own small transaction and never
 * throws: a problem here is logged and the transaction carries on exactly as before.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoutingAttemptRecorder {

    private final RoutingAttemptRepository repository;

    /** A vendor is about to be called for this transaction (status PENDING). */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void started(String transactionRef, String subProductId, String accountId, BigDecimal amount,
                        RoutingVendorChooser.Choice choice) {
        try {
            RoutingAttempt a = new RoutingAttempt();
            a.setTransactionRef(transactionRef);
            a.setSubProductId(subProductId);
            a.setAccountType(RoutingVendorChooser.accountTypeOf(accountId));
            a.setAccountId(accountId);
            a.setProfileId(choice.profileId());
            a.setVendorId(choice.vendor().getId());
            a.setVendorName(choice.vendor().getVendorName());
            a.setAttemptNo(1);
            a.setAmount(amount);
            a.setStatus("PENDING");
            a.setUsedDefault(false);
            a.setMessage("Routing \"" + choice.profileName() + "\"");
            repository.save(a);
        } catch (Exception e) {
            log.error("[ROUTING] Could not save the attempt for {}: {}", transactionRef, e.getMessage());
        }
    }

    /** The vendor answered (or the final status became known). PENDING answers leave the row as it is. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void finished(String transactionRef, String vendorStatus, String message) {
        try {
            String status = normalize(vendorStatus);
            if (status == null) {
                return;
            }
            List<RoutingAttempt> rows = repository.findByTransactionRef(transactionRef);
            if (rows.isEmpty()) {
                return;
            }
            RoutingAttempt a = rows.get(0);
            a.setStatus(status);
            a.setUpdatedAt(LocalDateTime.now());
            if (message != null && !message.isBlank()) {
                String m = (a.getMessage() == null ? "" : a.getMessage() + " · ") + message.trim();
                a.setMessage(m.length() > 500 ? m.substring(0, 500) : m);
            }
            repository.save(a);
        } catch (Exception e) {
            log.error("[ROUTING] Could not update the attempt for {}: {}", transactionRef, e.getMessage());
        }
    }

    /** The vendor id a routed transaction was sent to, if routing chose it. Empty = it used the default routing. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<String> routedVendorId(String transactionRef) {
        try {
            return repository.findByTransactionRef(transactionRef).stream()
                    .filter(a -> !Boolean.TRUE.equals(a.getUsedDefault()) && a.getVendorId() != null)
                    .map(RoutingAttempt::getVendorId)
                    .findFirst();
        } catch (Exception e) {
            log.error("[ROUTING] Could not read the attempt for {}: {}", transactionRef, e.getMessage());
            return Optional.empty();
        }
    }

    /** SUCCESS / FAILED for a final answer, null while still pending or unknown. */
    static String normalize(String vendorStatus) {
        if (vendorStatus == null) {
            return null;
        }
        String s = vendorStatus.trim().toUpperCase(Locale.ROOT);
        if (s.equals("SUCCESS") || s.equals("SUCCESSFUL") || s.equals("COMPLETED")) {
            return "SUCCESS";
        }
        if (s.equals("FAILED") || s.equals("FAILURE") || s.equals("REJECTED") || s.equals("REFUNDED")
                || s.equals("REVERSED")) {
            return "FAILED";
        }
        if (s.equals("NOT_PROCESSED")) {
            return "NOT_PROCESSED";
        }
        return null;
    }
}
