package com.scs.admin.orchestrator;

import com.scs.admin.service.routing.RoutingAttemptRecorder;
import com.scs.admin.service.routing.RoutingPathVendors;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.scs.admin.dto.RequestHeaderMetaDto;
import com.scs.admin.entities.PgTransactionMapping;
import com.scs.admin.entities.Scheme;
import com.scs.admin.entities.VendorRouting;
import com.scs.admin.paymentgateway.PGCreateOrderCommand;
import com.scs.admin.paymentgateway.PaymentGatewayInitiator;
import com.scs.admin.paymentgateway.PaymentGatewayInitiatorFactory;
import com.scs.admin.repositories.PgTransactionMappingRepository;
import com.scs.admin.repositories.SchemeRepository;
import com.scs.admin.repositories.VendorRoutingRepository;
import com.scs.admin.request.SchemeRateRequest;
import com.scs.admin.response.CommonResponse;
import com.scs.admin.response.PgStatusResponse;
import com.scs.admin.response.PgUnifiedOrderResponse;
import com.scs.admin.response.SchemeRateResponse;
import com.scs.admin.service.impl.SchemeRateServiceImpl;
import com.scs.admin.service.impl.SubProductsServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class PGOrchestrator {

    private final VendorRoutingRepository vendorRoutingRepository;
    private final PgTransactionMappingRepository pgTransactionMappingRepository;
    private final PaymentGatewayInitiatorFactory factory;
    private final SchemeRepository schemeRepository;
    private final SchemeRateServiceImpl schemeRateServiceImpl;
    private final SubProductsServiceImpl subProductsServiceImpl;
    private final RoutingPathVendors routingPathVendors;
    private final RoutingAttemptRecorder routingAttemptRecorder;

    // CREATE ORDER
    public PgUnifiedOrderResponse initiate(PGCreateOrderCommand command, RequestHeaderMetaDto requestHeaderMetaDtoMeta) throws JsonProcessingException {

        log.info("PG Initiate request received. subProductId={}, amount={}, initiatedBy={}, ipAddress={}",
                command.getSubProductId(),
                command.getAmount(),
                command.getInitiatedBy(),
                requestHeaderMetaDtoMeta.getIpAddress());

            // =========================================================
            // VALIDATE SUB PRODUCT VISIBILITY
            // =========================================================
            if (!subProductsServiceImpl.isSubProductVisible(command.getSubProductId())) {
                throw new IllegalArgumentException(
                        "Selected sub product is currently not visible."
                );
            }

            log.info("SubProduct is visible and available for wallet transfer. subProductId={}", command.getSubProductId());

            Scheme scheme = schemeRepository.findBySchemeCode(command.getSchemeCode())
                    .orElseThrow(() -> new IllegalArgumentException("Scheme not found. Please contact admin"));

            if (!Boolean.TRUE.equals(scheme.getIsActive())) {
                log.warn("Scheme is inactive for schemeCode={}", command.getSchemeCode());
                throw new IllegalArgumentException("Scheme is inactive. Please contact admin");
            }

            CommonResponse<SchemeRateResponse> schemeRateResponse =
                    schemeRateServiceImpl.getSchemeRate(
                            new SchemeRateRequest(
                                    command.getSchemeCode(),
                                    command.getAmount()));

            if (schemeRateResponse.getData() == null
                    || !Boolean.TRUE.equals(schemeRateResponse.getData().isExists())) {

                log.warn("No matching slab found for SchemeCode={}, Amount={}",
                        command.getSchemeCode(),
                        command.getAmount());

                throw new IllegalArgumentException(
                        schemeRateResponse.getMessage());
            }

            log.debug("Scheme is activate ={}",
                    command.getSchemeCode());

            log.debug("Fetching vendor routing for subProductId={}",
                    command.getSubProductId());

            VendorRouting routing =
                    vendorRoutingRepository
                            .findBySubProductId(command.getSubProductId());

            if (routing == null) {
                log.error("No routing found for subProductId={}",
                        command.getSubProductId());
                throw new RuntimeException("Vendor routing not found");
            }

            String vendorName =
                    routing.getRoutingPriority1()
                            .getVendorName();

            log.info("Vendor selected for subProductId={} is vendorName={}",
                    command.getSubProductId(),
                    vendorName);

            // Payment Vendor Routing: the order stays on this PG vendor (each PG integration reads its own
            // credentials); routing can only allow or refuse it (on/off, amount, limits) for this account.
            // Unchanged when routing does not apply.
            RoutingPathVendors.PathChoice pathChoice = routingPathVendors.forPaymentWithVendor(
                    command.getSubProductId(), command.getInitiatedBy(),
                    command.getAmount() == null ? null : java.math.BigDecimal.valueOf(command.getAmount()),
                    routing.getRoutingPriority1(),
                    "Payment collection is not available for this account right now.");
            if (pathChoice.refused()) {
                throw new IllegalArgumentException(pathChoice.refusal());
            }

            PaymentGatewayInitiator initiator =
                    factory.get(vendorName);

            log.debug("PaymentInitiator resolved for vendorName={}", vendorName);

            PgUnifiedOrderResponse response =
                    initiator.initiate(command, requestHeaderMetaDtoMeta);

            if (!pathChoice.useDefault() && response != null && response.getOrderId() != null) {
                routingAttemptRecorder.started(response.getOrderId(), command.getSubProductId(),
                        command.getInitiatedBy(),
                        command.getAmount() == null ? null : java.math.BigDecimal.valueOf(command.getAmount()),
                        pathChoice.routing());
            }

            log.info("PG initiate completed successfully for vendorName={}, subProductId={}",
                    vendorName,
                    command.getSubProductId());

            return response;

    }

    @Transactional
    public void checkStatusForPendingTransactions() {

        List<PgTransactionMapping> pendingList = pgTransactionMappingRepository.findByStatus("PENDING");
        log.info("[ORCH_SCHEDULER] Found {} pending transactions", pendingList.size());

        for (PgTransactionMapping txn : pendingList) {
            String orderId = txn.getOrderId();
            log.info("[1] Checking status for pending ORDER_ID={}", orderId);

            try {

                PaymentGatewayInitiator initiator =
                        factory.get(txn.getVendorName());

                PgStatusResponse vendorResponse = initiator.checkStatus(orderId);

            } catch (Exception e) {
                log.error("[ORCH_SCHEDULER] Error while checking status for ORDER_ID={} | {}",
                        orderId, e.getMessage(), e);
            }
        }
    }
}