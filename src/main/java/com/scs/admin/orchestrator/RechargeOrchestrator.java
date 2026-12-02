package com.scs.admin.orchestrator;

import com.scs.admin.commons.CommonFunctions;
import com.scs.admin.dto.AbstractWalletAmountTable;
import com.scs.admin.dto.RetailersExtraColumnsDto;
import com.scs.admin.entities.*;
import com.scs.admin.entities.enums.WalletType;
import com.scs.admin.entities.vendor.Vendors;
import com.scs.admin.repositories.*;
import com.scs.admin.request.DthCustomerInfoRequest;
import com.scs.admin.request.MobileLookupRequest;
import com.scs.admin.request.RechargePlanRequest;
import com.scs.admin.request.RechargeRequest;
import com.scs.admin.response.*;
import com.scs.admin.service.DmtVendorService;
import com.scs.admin.service.RechargeCallbackHandler;
import com.scs.admin.service.RechargeVendorService;
import com.scs.admin.service.impl.SubProductsServiceImpl;
import com.scs.admin.service.routing.RoutingAttemptRecorder;
import com.scs.admin.service.routing.RoutingVendorChooser;
import com.scs.admin.util.CommonMethods;
import com.scs.admin.util.DmtVendorFactory;
import com.scs.admin.util.RechargeVendorFactory;
import com.scs.admin.util.TokenUtil;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

@Service
@Slf4j
public class RechargeOrchestrator {


    @Autowired
    private SubProductsRepository subProductsRepository;

    @Autowired
    private CommonMethods commonMethods;

    @Autowired
    private TokenUtil tokenUtil;

    @Autowired
    private CommonFunctions commonFunctions;

    @Autowired
    private SchemeRateRepository schemeRateRepository;

    @Autowired
    private VendorRoutingRepository vendorRoutingRepository;

    @Autowired
    private VendorCredentialsRepository vendorCredentialsRepository;

    @Autowired
    private RechargeTransactionRepository rechargeTransactionRepository;

    @Autowired
    private RechargeCallbackRepository rechargeCallbackRepository;

    @Autowired
    private SchemeRepository schemeRepository;

    @Autowired
    private RechargeVendorFactory vendorFactory;

    @Autowired
    private SubProductsServiceImpl subProductsServiceImpl;

    @Autowired
    private RoutingVendorChooser routingVendorChooser;

    @Autowired
    private RoutingAttemptRecorder routingAttemptRecorder;

    @Autowired
    private com.scs.admin.repositories.VendorRepository vendorRepository;


    @Transactional
    public RechargeResponse recharge(RechargeRequest request, Double latitude, Double longitude, String ipAddress) {

        String loggedInHierarchyId = tokenUtil.extractHierarchyId();
        request.setRetailerId(loggedInHierarchyId);

        request.setRechargeType("0");

        String orderId = "TXN" + commonMethods.generateBaseTransactionId();
        log.info("[PROCESS RECHARGE] Starting transaction | orderId={}", orderId);

        //Validate Scheme Active or Not
        Scheme scheme = schemeRepository.findBySchemeCode(request.getSchemeCode())
                .orElseThrow(() -> new RuntimeException("Scheme is not activated. Please contact admin"));

        if (!Boolean.TRUE.equals(scheme.getIsActive())) {
            log.warn("Scheme is inactive for schemeCode={}", request.getSchemeCode());
            throw new RuntimeException("Scheme is inactive. Please contact admin");
        }

        // 1 Validate SubProduct
        SubProducts subProducts = subProductsRepository.findById(request.getSubProductId())
                .orElseThrow(() -> new RuntimeException("SubProduct not found"));

        if (!subProductsServiceImpl.isSubProductVisible(subProducts.getId()))
        {
            throw new IllegalArgumentException("Selected sub product is currently not visible.");
        }

        log.info("Sub Product is visible and available for wallet transfer. subProductId={}", subProducts.getId());

        WalletType walletType = WalletType.valueOf(subProducts.getWalletType());

        String transactionType =
                request.getOperatorName() + "(" + request.getOperatorCode() + ")";

        // 2 Check Retailer Balance
        BigDecimal availableBalance =
                commonMethods.getCurrentBalance(request.getRetailerId(), walletType.name());

        SchemeRate selectedScheme = schemeRateRepository
                .findSchemeRateByCodeAndOperatorAndAmount(
                        request.getSchemeCode(),
                        transactionType,
                        request.getAmount().doubleValue())
                .orElseThrow(() -> new RuntimeException("No matching scheme rate found for amount: " + request.getAmount()));

        commonMethods.validateDebitTransaction(
                request.getRetailerId(),
                walletType,
                availableBalance,
                request.getAmount(),
                BigDecimal.valueOf(selectedScheme.getGross())
        );

        // 3 Resolve Vendor: Payment Vendor Routing when it applies to this account, otherwise the
        //   default Vendor Routing exactly as before. Checked before any debit.
        RoutingVendorChooser.Choice routingChoice =
                routingVendorChooser.choose(request.getSubProductId(), request.getRetailerId(), request.getAmount());
        if (routingChoice.refused()) {
            log.warn("[PROCESS RECHARGE] Refused by routing before debit: orderId={}, reason={}",
                    orderId, routingChoice.refusal());
            throw new RuntimeException(routingChoice.refusal());
        }

        Vendors vendor = null;
        VendorCredentials credentials = null;
        RechargeVendorService vendorService = null;

        if (routingChoice.useDefault()) {
            VendorRouting routing =
                    vendorRoutingRepository.findBySubProductId(request.getSubProductId());

            vendor = CommonMethods.getVendors(routing);
            Vendors defaultVendor = vendor;

            credentials =
                    vendorCredentialsRepository
                            .findByVendorIdAndProductId(
                                    defaultVendor.getId(),
                                    defaultVendor.getProduct().getId())
                            .orElseThrow(() -> new RuntimeException("Vendor credentials not found"));

            // 4 Get vendor implementation
            vendorService =
                    vendorFactory.getVendor(vendor.getVendorName());
        } else {
            // Routing: the first vendor in order that has credentials and an implementation.
            for (Vendors candidate : routingChoice.vendors()) {
                Optional<VendorCredentials> creds = vendorCredentialsRepository
                        .findByVendorIdAndProductId(candidate.getId(), candidate.getProduct().getId());
                RechargeVendorService impl = vendorFactory.getVendor(candidate.getVendorName());
                if (creds.isPresent() && impl != null) {
                    vendor = candidate;
                    credentials = creds.get();
                    vendorService = impl;
                    break;
                }
                log.warn("[PROCESS RECHARGE] Routing vendor {} skipped: credentials={}, implementation={}",
                        candidate.getVendorName(), creds.isPresent(), impl != null);
            }
            if (vendor == null) {
                throw new RuntimeException("This service is not available right now. Please try again later.");
            }
            routingChoice = routingChoice.withVendor(vendor);
        }

        // 5 Debit wallet (PENDING)
        AbstractWalletAmountTable wallet =
                commonMethods.getWalletByType(walletType.name(), request.getRetailerId());

        String baseTxnId = orderId.startsWith("TXN") ? orderId.substring(3) : orderId;

        RetailersExtraColumnsDto retailerExtraColumns =
                RetailersExtraColumnsDto.builder()
                        .medium(request.getMedium())
                        .clientIp(ipAddress)
                        .requestDomainName(request.getRequestDomainName())
                        .latitude(latitude)
                        .longitude(longitude)
                        .build();

        commonMethods.updateWallet(
                wallet,
                request.getRetailerId(),
                walletType,
                request.getAmount(),
                "Debit",
                baseTxnId,
                "PENDING",
                "DEBIT",
                subProducts.getSubProductCode(),
                request.getCustomerNumber(),
                "Recharge for " + request.getCustomerNumber(),
                selectedScheme.getSchemeCode(),
                retailerExtraColumns,
                vendor.getVendorName(),
                selectedScheme.getOperatorName()
        );

        if (!routingChoice.useDefault()) {
            routingAttemptRecorder.started(orderId, request.getSubProductId(), request.getRetailerId(),
                    request.getAmount(), routingChoice);
        }

        RechargeResponse rechargeResponse;
        try {
            rechargeResponse = vendorService.recharge(request,orderId, credentials);
        } catch (RuntimeException e) {
            // The recharge is rolled back (no debit stays), so this try does not count toward routing limits.
            if (!routingChoice.useDefault()) {
                routingAttemptRecorder.finished(orderId, "NOT_PROCESSED", e.getMessage());
            }
            throw e;
        }

        if (!routingChoice.useDefault() && rechargeResponse != null) {
            routingAttemptRecorder.finished(orderId, rechargeResponse.getStatus(), rechargeResponse.getMessage());
        }
        return rechargeResponse;

    }

    public String checkBalance(RechargeRequest request) {

        VendorRouting routing =
                vendorRoutingRepository.findBySubProductId(request.getSubProductId());

        Vendors vendor = CommonMethods.getVendors(routing);

        VendorCredentials credentials =
                vendorCredentialsRepository
                        .findByVendorIdAndProductId(
                                vendor.getId(),
                                vendor.getProduct().getId())
                        .orElseThrow(() ->
                                new RuntimeException("Vendor credentials not found"));

        RechargeVendorService vendorService =
                vendorFactory.getVendor(vendor.getVendorName());

        return vendorService.checkBalance(request, credentials);
    }


    public String checkStatus(RechargeRequest request) {

        VendorRouting routing =
                vendorRoutingRepository.findBySubProductId(request.getSubProductId());

        Vendors vendor = CommonMethods.getVendors(routing);

        // The vendor that took this recharge when routing chose it; otherwise the default as before.
        Vendors routedVendor = routedVendor(request.getTransactionRef());
        if (routedVendor != null) {
            vendor = routedVendor;
        }
        Vendors statusVendor = vendor;

        VendorCredentials credentials =
                vendorCredentialsRepository
                        .findByVendorIdAndProductId(
                                statusVendor.getId(),
                                statusVendor.getProduct().getId())
                        .orElseThrow(() ->
                                new RuntimeException("Vendor credentials not found"));

        RechargeVendorService vendorService =
                vendorFactory.getVendor(vendor.getVendorName());

        return vendorService.checkStatus(request, credentials);
    }

    /** The vendor routing chose for this transaction (saved in routing_attempts), or null. */
    private Vendors routedVendor(String transactionRef) {
        if (transactionRef == null) {
            return null;
        }
        return routingAttemptRecorder.routedVendorId(transactionRef)
                .flatMap(vendorRepository::findById)
                .orElse(null);
    }

    public String checkStatusDb(RechargeRequest request) {
        RechargeTransaction transaction =
                rechargeTransactionRepository
                        .findByTransactionRef(request.getTransactionRef())
                        .orElseThrow(() -> new RuntimeException("Transaction not found"));

        return transaction.getStatus();
    }

    @Transactional
    public String processRechargeCallback(String vendorCode,
                                          Map<String, String> payload,
                                          HttpServletRequest request) {

        log.info("[RECHARGE_CALLBACK] Vendor={} Payload={}", vendorCode, payload);

        LocalDateTime receivedAt = LocalDateTime.now();
        String clientIp = request.getRemoteAddr();

        try {

            Object vendorService = vendorFactory.getVendor(vendorCode);

            if (!(vendorService instanceof RechargeCallbackHandler handler)) {

                log.error("No recharge callback handler found for vendor={}", vendorCode);
                return "Handler not found";
            }

            String s = handler.handleCallback(payload, request);
            String vendorResponse = handler.handleCallback(payload, request);

            // Log callback event for auditing
            commonFunctions.saveCallbackEventLog(
                    payload.toString(),
                    receivedAt,
                    clientIp,
                    "Callback processed for vendor = " + vendorCode,
                    LocalDateTime.now()
            );

            return vendorResponse;

        } catch (Exception e) {

            log.error("Recharge callback error {}", e.getMessage(), e);
            return "ERROR";
        }
    }

    public MobileLookupResponse mobileLookup(MobileLookupRequest request) {

        VendorRouting routing =
                vendorRoutingRepository.findBySubProductId(request.getSubProductId()); // or config-based

        Vendors vendor = CommonMethods.getVendors(routing);

        VendorCredentials credentials =
                vendorCredentialsRepository
                        .findByVendorIdAndProductId(
                                vendor.getId(),
                                vendor.getProduct().getId())
                        .orElseThrow(() ->
                                new RuntimeException("Vendor credentials not found"));

        RechargeVendorService vendorService =
                vendorFactory.getVendor(vendor.getVendorName());

        return vendorService.mobileLookup(request, credentials);
    }

    public OperatorResponse getOperatorCodes(MobileLookupRequest request) {

        VendorRouting routing =
                vendorRoutingRepository.findBySubProductId(request.getSubProductId());

        Vendors vendor = CommonMethods.getVendors(routing);

        VendorCredentials credentials =
                vendorCredentialsRepository
                        .findByVendorIdAndProductId(
                                vendor.getId(),
                                vendor.getProduct().getId())
                        .orElseThrow(() ->
                                new RuntimeException("Vendor credentials not found"));

        RechargeVendorService vendorService =
                vendorFactory.getVendor(vendor.getVendorName());

        return vendorService.getOperatorCodes(credentials);
    }

    public RechargePlanResponse getRechargePlans(RechargePlanRequest request) {

        VendorRouting routing =
                vendorRoutingRepository.findBySubProductId(request.getSubProductId());

        Vendors vendor = CommonMethods.getVendors(routing);

        VendorCredentials credentials =
                vendorCredentialsRepository
                        .findByVendorIdAndProductId(
                                vendor.getId(),
                                vendor.getProduct().getId())
                        .orElseThrow(() ->
                                new RuntimeException("Vendor credentials not found"));

        RechargeVendorService vendorService =
                vendorFactory.getVendor(vendor.getVendorName());

        return vendorService.getRechargePlans(request, credentials);
    }

    public DthCustomerInfoResponse getDthCustomerInfo(
            DthCustomerInfoRequest request) {

        VendorRouting routing =
                vendorRoutingRepository
                        .findBySubProductId(request.getSubProductId());

        Vendors vendor =
                CommonMethods.getVendors(routing);

        VendorCredentials credentials =
                vendorCredentialsRepository
                        .findByVendorIdAndProductId(
                                vendor.getId(),
                                vendor.getProduct().getId())
                        .orElseThrow(() ->
                                new RuntimeException(
                                        "Vendor credentials not found"));

        RechargeVendorService vendorService =
                vendorFactory.getVendor(
                        vendor.getVendorName());

        return vendorService.getDthCustomerInfo(
                request,
                credentials);
    }
}
