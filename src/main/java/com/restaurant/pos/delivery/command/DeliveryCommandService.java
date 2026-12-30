package com.restaurant.pos.delivery.command;

import com.restaurant.pos.accounting.service.AccountingPostingService;
import com.restaurant.pos.client.domain.Client;
import com.restaurant.pos.client.domain.Organization;
import com.restaurant.pos.client.repository.ClientRepository;
import com.restaurant.pos.client.repository.OrganizationRepository;
import com.restaurant.pos.common.dto.ConfigurationDto;
import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.common.service.SystemConfigurationService;
import com.restaurant.pos.delivery.event.DeliveryOrderPlacedEvent;
import com.restaurant.pos.invoice.domain.Invoice;
import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.domain.OrderLine;
import com.restaurant.pos.order.domain.OrderType;
import com.restaurant.pos.order.domain.TaxType;
import com.restaurant.pos.order.repository.OrderRepository;
import com.restaurant.pos.order.service.OrderService;
import com.restaurant.pos.payment.dto.RazorpayOrderResponse;
import com.restaurant.pos.payment.service.RazorpayService;
import com.restaurant.pos.print.domain.PrintJobKind;
import com.restaurant.pos.print.service.PrintJobService;
import com.restaurant.pos.product.domain.Product;
import com.restaurant.pos.product.domain.ProductChannel;
import com.restaurant.pos.product.repository.ProductRepository;
import com.restaurant.pos.push.service.PushNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeliveryCommandService {

    private final ClientRepository clientRepository;
    private final OrganizationRepository organizationRepository;
    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final SystemConfigurationService systemConfigurationService;
    private final PrintJobService printJobService;
    private final PushNotificationService pushNotificationService;
    private final RazorpayService razorpayService;
    private final ApplicationEventPublisher eventPublisher;
    private final OrderService orderService;
    private final AccountingPostingService accountingPostingService;
    private final com.restaurant.pos.purchasing.repository.CustomerRepository customerRepository;

    @Transactional
    public Map<String, Object> createPaymentOrder(CreateDeliveryPaymentCommand command) {
        UUID clientId = command.getClientId();
        UUID orgUuid = parseOrgId(command.getOrgId());
        validateSubscription(clientId, orgUuid);

        var clientOpt = clientRepository.findById(clientId);
        if (clientOpt.isEmpty()) {
            var orgOpt = organizationRepository.findById(clientId);
            if (orgOpt.isPresent()) {
                clientId = orgOpt.get().getClientId();
                if (orgUuid == null) {
                    orgUuid = orgOpt.get().getId();
                }
            }
        }

        ConfigurationDto config = systemConfigurationService.getConfigurationForClientAndBranch(clientId, orgUuid);

        if (!config.isOnlinePaymentEnabled() || config.getRazorpayKeyId() == null || config.getRazorpayKeyId().isBlank()
                || config.getRazorpayKeySecret() == null || config.getRazorpayKeySecret().isBlank()) {
            throw new BusinessException("Online payment is not configured or enabled for this restaurant.");
        }

        List<Map<String, Object>> items = command.getItems();
        if (items == null || items.isEmpty()) {
            throw new BusinessException("No items provided for payment calculation.");
        }

        BigDecimal grandTotal = calculateOrderTotal(clientId, orgUuid, items, config);

        String currency = systemConfigurationService.resolveDefaultCurrencyCode(clientId, orgUuid);
        if (currency == null) {
            throw new BusinessException("Default currency is not configured in Currency Master");
        }

        Map<String, Object> notes = new LinkedHashMap<>();
        notes.put("clientId", clientId.toString());
        if (orgUuid != null) notes.put("orgId", orgUuid.toString());
        if (command.getCustomerPhone() != null) notes.put("customerPhone", command.getCustomerPhone());
        if (command.getCustomerEmail() != null) notes.put("customerEmail", command.getCustomerEmail());

        RazorpayOrderResponse rzpOrder = razorpayService.createOrderWithKeys(
                config.getRazorpayKeyId(),
                config.getRazorpayKeySecret(),
                grandTotal,
                currency,
                "del_" + System.currentTimeMillis(),
                notes
        );

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("razorpayOrderId", rzpOrder.getOrderId());
        response.put("keyId",           rzpOrder.getKeyId());
        response.put("amount",          rzpOrder.getAmount());
        response.put("currency",        rzpOrder.getCurrency());
        response.put("grandTotal",      grandTotal);

        return response;
    }

    @Transactional
    public Map<String, Object> placeOrder(CreateDeliveryOrderCommand command) {
        try {
            UUID clientId = command.getClientId();
            UUID orgUuid = parseOrgId(command.getOrgId());
            validateSubscription(clientId, orgUuid);

            var clientOpt = clientRepository.findById(clientId);
            if (clientOpt.isEmpty()) {
                var orgOpt = organizationRepository.findById(clientId);
                if (orgOpt.isPresent()) {
                    clientId = orgOpt.get().getClientId();
                    if (orgUuid == null) {
                        orgUuid = orgOpt.get().getId();
                    }
                }
            }
            final UUID effectiveClientId = clientId;
            final UUID effectiveOrgId = orgUuid;

            String fulfillment    = command.getFulfillmentType() != null ? command.getFulfillmentType().toUpperCase() : "DELIVERY";
            String customerEmail  = command.getCustomerEmail() != null ? command.getCustomerEmail() : "";
            String customerName   = command.getCustomerName() != null ? command.getCustomerName() : "";
            String customerPhone  = command.getCustomerPhone() != null ? command.getCustomerPhone() : "";
            String deliveryAddress= command.getDeliveryAddress() != null ? command.getDeliveryAddress() : "";
            String note           = command.getNote() != null ? command.getNote() : "";
            String remarks        = command.getRemarks() != null ? command.getRemarks() : "";

            String paymentMethod     = command.getPaymentMethod() != null ? command.getPaymentMethod().toUpperCase() : "COD";
            String razorpayPaymentId = command.getRazorpayPaymentId();
            String razorpayOrderId   = command.getRazorpayOrderId();
            String razorpaySignature = command.getRazorpaySignature();

            List<Map<String, Object>> items = command.getItems();
            if (items == null || items.isEmpty()) {
                throw new BusinessException("No items in order");
            }

            ConfigurationDto config = null;
            try {
                config = systemConfigurationService.getConfigurationForClientAndBranch(clientId, orgUuid);
            } catch (Exception e) {
                log.warn("[Delivery] Failed to fetch system configuration, using fallback defaults", e);
            }

            boolean isOnlinePayment = "ONLINE".equals(paymentMethod) || "RAZORPAY".equals(paymentMethod);
            if (isOnlinePayment) {
                if (config == null || config.getRazorpayKeySecret() == null || config.getRazorpayKeySecret().isBlank()) {
                    throw new BusinessException("Payment gateway is not configured for this restaurant.");
                }
                boolean valid = razorpayService.verifyPaymentSignatureWithSecret(
                        razorpayOrderId, razorpayPaymentId, razorpaySignature, config.getRazorpayKeySecret());
                if (!valid) {
                    throw new BusinessException("Payment signature verification failed. Order not confirmed.");
                }
            }

            String orderNo = "DEL-" + System.currentTimeMillis();
            String description = buildDescription(customerEmail, customerName, customerPhone, deliveryAddress, note);

            BigDecimal latitude = command.getLatitude();
            BigDecimal longitude = command.getLongitude();

            if ("DELIVERY".equalsIgnoreCase(fulfillment) && orgUuid != null && latitude != null && longitude != null) {
                final double customerLat = latitude.doubleValue();
                final double customerLng = longitude.doubleValue();
                organizationRepository.findById(orgUuid).ifPresent(org -> {
                    if (org.getDeliveryRadiusKm() != null && org.getDeliveryRadiusKm() > 0
                            && org.getLatitude() != null && org.getLongitude() != null) {
                        double distKm = haversineDistanceKm(
                                org.getLatitude(), org.getLongitude(),
                                customerLat, customerLng);
                        if (distKm > org.getDeliveryRadiusKm()) {
                            throw new BusinessException(String.format(
                                    "Your location is %.1f km away. Delivery is only available within %.0f km of the restaurant.",
                                    distKm, org.getDeliveryRadiusKm()));
                        }
                    }
                });
            }

            Order order = Order.builder()
                    .id(UUID.randomUUID())
                    .orderNo(orderNo)
                    .orderType(OrderType.SALE)
                    .orderStatus("PENDING")
                    .paymentStatus(isOnlinePayment ? "PAID" : "PENDING")
                    .orderSource("DELIVERY_WEB")
                    .fulfillmentType(fulfillment)
                    .description(description)
                    .remarks(remarks)
                    .reference(isOnlinePayment ? ("RAZORPAY:" + razorpayPaymentId) : "COD")
                    .orderDate(Instant.now())
                    .isactive("Y")
                    .build();

            order.setClientId(clientId);
            order.setOrgId(orgUuid);
            order.setLatitude(latitude);
            order.setLongitude(longitude);

            boolean gstEnabled = config != null && config.isTaxEnabled();
            boolean pricesIncludeTax = config != null && config.isPricesIncludeTax();
            int decimalPlaces = (config != null && config.getCurrencyDecimalPlaces() != null) ? config.getCurrencyDecimalPlaces() : 2;

            BigDecimal baseRate = BigDecimal.ZERO;
            List<Map<String, Object>> taxRatesList = new ArrayList<>();
            String defaultTaxId = config != null ? config.getTaxDefaultId() : null;

            if (config != null && config.getTaxRates() != null) {
                for (Object rateObj : config.getTaxRates()) {
                    if (rateObj instanceof Map) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> rateMap = (Map<String, Object>) rateObj;
                        taxRatesList.add(rateMap);
                    }
                }
            }

            if (gstEnabled && !taxRatesList.isEmpty()) {
                Map<String, Object> defaultRateMap = null;
                if (defaultTaxId != null) {
                    defaultRateMap = taxRatesList.stream()
                            .filter(r -> defaultTaxId.equals(String.valueOf(r.get("id"))))
                            .findFirst().orElse(null);
                }
                if (defaultRateMap == null) {
                    defaultRateMap = taxRatesList.get(0);
                }
                if (defaultRateMap != null && defaultRateMap.get("value") != null) {
                    try {
                        baseRate = new BigDecimal(String.valueOf(defaultRateMap.get("value")));
                    } catch (Exception ignored) {}
                }
            }

            BigDecimal totalTaxableAmount = BigDecimal.ZERO;
            BigDecimal totalTaxAmount = BigDecimal.ZERO;
            BigDecimal totalGrossAmount = BigDecimal.ZERO;
            BigDecimal grandTotal = BigDecimal.ZERO;

            for (Map<String, Object> cartItem : items) {
                String rawProdId = String.valueOf(cartItem.get("productId"));
                if (rawProdId.contains("_var_")) {
                    rawProdId = rawProdId.substring(0, rawProdId.indexOf("_var_"));
                }
                UUID productId = UUID.fromString(rawProdId);
                int qty = ((Number) cartItem.get("quantity")).intValue();

                Optional<Product> productOpt = findDeliverableProduct(productId, effectiveClientId, effectiveOrgId);

                if (productOpt.isEmpty()) {
                    throw new BusinessException("Invalid or unavailable item: " + productId);
                }

                Product p = productOpt.get();
                com.restaurant.pos.product.service.PublicPricing.requirePositiveQuantity(qty);
                var priced = com.restaurant.pos.product.service.PublicPricing.price(p, variantIdOf(cartItem));
                BigDecimal faceUnit = priced.unitPrice();
                String lineProductName = priced.name();

                UUID variantUuid = null;
                if (cartItem.get("variantId") != null) {
                    try { variantUuid = UUID.fromString(String.valueOf(cartItem.get("variantId"))); } catch (Exception ignored) {}
                } else if (cartItem.get("variant_id") != null) {
                    try { variantUuid = UUID.fromString(String.valueOf(cartItem.get("variant_id"))); } catch (Exception ignored) {}
                }

                BigDecimal quantity = BigDecimal.valueOf(qty);
                BigDecimal grossLineAmount = faceUnit.multiply(quantity);

                boolean isPackaged = p.isPackagedGood();
                BigDecimal rate = BigDecimal.ZERO;
                if (gstEnabled) {
                    if (isPackaged) {
                        rate = p.getTaxRate() != null ? p.getTaxRate() : baseRate;
                    } else {
                        rate = baseRate;
                    }
                }

                boolean isInclusive = gstEnabled && (isPackaged || pricesIncludeTax);

                BigDecimal baseUnit;
                BigDecimal lineTotal;
                BigDecimal taxable;
                BigDecimal tax;

                if (isInclusive && rate.compareTo(BigDecimal.ZERO) > 0) {
                    baseUnit = faceUnit.divide(BigDecimal.ONE.add(rate.divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_UP)), 10, RoundingMode.HALF_UP);
                    lineTotal = grossLineAmount.setScale(decimalPlaces, RoundingMode.HALF_UP);
                    taxable = lineTotal.divide(BigDecimal.ONE.add(rate.divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_UP)), decimalPlaces, RoundingMode.HALF_UP);
                    tax = lineTotal.subtract(taxable);
                } else {
                    baseUnit = faceUnit;
                    taxable = grossLineAmount.setScale(decimalPlaces, RoundingMode.HALF_UP);
                    tax = taxable.multiply(rate.divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_UP)).setScale(decimalPlaces, RoundingMode.HALF_UP);
                    lineTotal = taxable.add(tax);
                }

                String taxCode = null;
                String taxName = null;
                if (gstEnabled && rate.compareTo(BigDecimal.ZERO) > 0) {
                    final BigDecimal finalRate = rate;
                    Map<String, Object> matchedRate = taxRatesList.stream()
                            .filter(r -> {
                                try {
                                    return new BigDecimal(String.valueOf(r.get("value"))).compareTo(finalRate) == 0;
                                } catch (Exception e) {
                                    return false;
                                }
                            })
                            .findFirst().orElse(null);

                    if (matchedRate != null) {
                        taxCode = (String) matchedRate.get("code");
                        taxName = (String) matchedRate.get("name");
                    }
                    if (taxCode == null) {
                        taxCode = "GST_" + rate.toPlainString();
                    }
                    if (taxName == null) {
                        taxName = "GST " + rate.toPlainString() + "%";
                    }
                }

                TaxType taxType = isInclusive ? TaxType.INCLUSIVE : (gstEnabled && rate.compareTo(BigDecimal.ZERO) > 0 ? TaxType.EXCLUSIVE : TaxType.NONE);

                OrderLine line = OrderLine.builder()
                        .productId(productId)
                        .productName(lineProductName)
                        .variantId(variantUuid)
                        .categoryName(p.getCategory() != null ? p.getCategory().getName() : null)
                        .isPackagedGood(isPackaged)
                        .quantity(quantity)
                        .unitOfMeasure(p.getUom() != null ? p.getUom().getName() : "units")
                        .unitPrice(faceUnit)
                        .taxRate(rate)
                        .taxAmount(tax)
                        .discountAmount(BigDecimal.ZERO)
                        .lineTotal(lineTotal)
                        .grossLineAmount(grossLineAmount)
                        .unitPriceExTax(baseUnit.setScale(4, RoundingMode.HALF_UP))
                        .taxableAmount(taxable)
                        .taxType(taxType)
                        .taxSnapshotRate(rate)
                        .taxCode(taxCode)
                        .taxName(taxName)
                        .allocatedOrderDiscount(BigDecimal.ZERO)
                        .isactive("Y")
                        .build();

                order.addLine(line);

                totalTaxableAmount = totalTaxableAmount.add(taxable);
                totalTaxAmount = totalTaxAmount.add(tax);
                totalGrossAmount = totalGrossAmount.add(grossLineAmount);
                grandTotal = grandTotal.add(lineTotal);
            }

            order.setGrossAmount(totalGrossAmount);
            order.setTotalTaxAmount(totalTaxAmount);
            order.setTotalDiscountAmount(BigDecimal.ZERO);
            order.setTotalAmount(grandTotal);
            order.setGrandTotal(grandTotal);

            if (isOnlinePayment) {
                if (orderRepository.existsByClientIdAndReferenceContaining(effectiveClientId, razorpayPaymentId)) {
                    throw new BusinessException("This payment has already been used for another order.");
                }
                long paid = razorpayService.fetchOrderAmountInPaise(
                        razorpayOrderId, config.getRazorpayKeyId(), config.getRazorpayKeySecret());
                if (paid < grandTotal.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()) {
                    throw new BusinessException("The payment does not cover this order. Please contact the restaurant "
                            + "with payment reference " + razorpayPaymentId + ".");
                }
            }

            Order saved = orderRepository.save(order);
            log.info("[DeliveryCommandService] Order placed: {} (orderNo={}) for client={} org={}",
                    saved.getId(), saved.getOrderNo(), clientId, orgUuid);

            // ── Auto-settle online-paid delivery orders ──
            if (isOnlinePayment) {
                try {
                    saved.setOrderStatus("COMPLETED");
                    saved.setPaymentStatus("PAID");
                    saved = orderRepository.save(saved);

                    Invoice invoice = orderService.generateInvoice(saved);
                    if (invoice != null) {
                        invoice.setStatus("PAID");
                        invoice.setAmountDue(BigDecimal.ZERO);
                    }
                    orderService.generatePayment(saved, "ONLINE", null,
                            saved.getGrandTotal(), "Auto-settled: Delivery online payment (RAZORPAY:" + razorpayPaymentId + ")");
                    // The order is already final, so no later status change would take the stock out.
                    orderService.deductStockForSale(saved);
                    accountingPostingService.postSaleCogs(saved);
                    log.info("[DeliveryCommandService] Online-paid order auto-settled: {} invoice+payment created", saved.getId());
                } catch (Exception ex) {
                    log.error("[DeliveryCommandService] Failed to auto-settle online-paid order {}", saved.getId(), ex);
                }
            }

            try {
                pushNotificationService.sendNewOrderPush(saved);
            } catch (Exception ex) {
                log.error("[DeliveryCommandService] Failed to trigger push notification", ex);
            }

            if (isKitchenPrintStatus(saved.getOrderStatus())) {
                try {
                    printJobService.enqueueForOrder(saved, PrintJobKind.KOT, "auto");
                } catch (Exception ex) {
                    log.warn("[DeliveryCommandService] Unable to enqueue print job for order {}", saved.getId(), ex);
                }
            }

            // ── Auto-create or link Customer in ERP ──
            if (customerEmail != null && !customerEmail.isBlank()) {
                try {
                    String normEmail = customerEmail.trim().toLowerCase();
                    var custOpt = customerRepository.findByEmailAndClientId(normEmail, effectiveClientId);
                    com.restaurant.pos.purchasing.domain.Customer customer;
                    if (custOpt.isPresent()) {
                        customer = custOpt.get();
                        boolean custChanged = false;
                        if ((customer.getName() == null || customer.getName().isBlank() || "Guest".equalsIgnoreCase(customer.getName()))
                                && customerName != null && !customerName.isBlank()) {
                            customer.setName(customerName.trim());
                            custChanged = true;
                        }
                        if ((customer.getPhone() == null || customer.getPhone().isBlank())
                                && customerPhone != null && !customerPhone.isBlank()) {
                            customer.setPhone(normalizePhone(customerPhone));
                            custChanged = true;
                        }
                        if ((customer.getAddress() == null || customer.getAddress().isBlank())
                                && deliveryAddress != null && !deliveryAddress.isBlank()) {
                            customer.setAddress(deliveryAddress.trim());
                            custChanged = true;
                        }
                    } else {
                        customer = com.restaurant.pos.purchasing.domain.Customer.builder()
                                .name((customerName != null && !customerName.isBlank()) ? customerName.trim() : normEmail.split("@")[0])
                                .email(normEmail)
                                .phone(normalizePhone(customerPhone))
                                .address(deliveryAddress != null && !deliveryAddress.isBlank() ? deliveryAddress.trim() : null)
                                .customerCategory("REGULAR")
                                .isactive("Y")
                                .build();
                        customer.setClientId(effectiveClientId);
                        customer.setOrgId(null);
                    }

                    if (customer.getOrderLinks() == null) {
                        customer.setOrderLinks(new ArrayList<>());
                    }
                    customer.getOrderLinks().add(com.restaurant.pos.purchasing.domain.Customer.OrderLink.builder()
                            .orderId(saved.getId())
                            .isPrimary(true)
                            .attachedAt(Instant.now().toString())
                            .build());

                    customer = customerRepository.save(customer);
                    saved.setCustomerId(customer.getId());
                    saved = orderRepository.save(saved);
                } catch (Exception ex) {
                    log.warn("[DeliveryCommandService] Failed to sync customer link for order {}", saved.getId(), ex);
                }
            }

            // Publish Domain Event
            eventPublisher.publishEvent(new DeliveryOrderPlacedEvent(this, saved));

            Map<String, Object> response = new LinkedHashMap<>();
            response.put("orderId",         saved.getId());
            response.put("orderNo",         saved.getOrderNo());
            response.put("status",          saved.getOrderStatus());
            response.put("paymentStatus",   saved.getPaymentStatus());
            response.put("fulfillmentType", saved.getFulfillmentType());
            response.put("grandTotal",      saved.getGrandTotal());

            return response;
        } catch (Exception ex) {
            log.error("[DeliveryCommandService] Failed to place order: {}", ex.getMessage(), ex);
            throw ex;
        }
    }

    @Transactional
    public Map<String, Object> saveCustomerProfile(Map<String, Object> payload) {
        String email = (String) payload.get("email");
        if (email == null || email.isBlank()) {
            throw new BusinessException("Customer email is required");
        }
        String clientIdStr = String.valueOf(payload.get("clientId"));
        UUID clientId = UUID.fromString(clientIdStr);
        UUID effectiveClientId = clientId;
        var clientOpt = clientRepository.findById(clientId);
        if (clientOpt.isEmpty()) {
            var orgOpt = organizationRepository.findById(clientId);
            if (orgOpt.isPresent()) {
                effectiveClientId = orgOpt.get().getClientId();
            }
        }

        String normalizedEmail = email.trim().toLowerCase();
        String fullName = payload.get("fullName") != null ? String.valueOf(payload.get("fullName")).trim() : null;
        if (fullName == null && payload.get("name") != null) {
            fullName = String.valueOf(payload.get("name")).trim();
        }
        String phone = payload.get("phone") != null ? normalizePhone(String.valueOf(payload.get("phone"))) : null;

        String address = payload.get("address") != null ? String.valueOf(payload.get("address")).trim() : "";
        String landmark = payload.get("landmark") != null ? String.valueOf(payload.get("landmark")).trim() : "";
        String city = payload.get("city") != null ? String.valueOf(payload.get("city")).trim() : "";
        String pincode = payload.get("pincode") != null ? String.valueOf(payload.get("pincode")).trim() : "";

        StringBuilder fullAddress = new StringBuilder();
        if (!address.isBlank()) fullAddress.append(address);
        if (!landmark.isBlank()) {
            if (fullAddress.length() > 0) fullAddress.append(", ");
            fullAddress.append("Near ").append(landmark);
        }
        if (!city.isBlank()) {
            if (fullAddress.length() > 0) fullAddress.append(", ");
            fullAddress.append(city);
        }
        if (!pincode.isBlank()) {
            if (fullAddress.length() > 0) fullAddress.append(" - ");
            fullAddress.append(pincode);
        }

        var customerOpt = customerRepository.findByEmailAndClientId(normalizedEmail, effectiveClientId);
        com.restaurant.pos.purchasing.domain.Customer customer;
        if (customerOpt.isPresent()) {
            customer = customerOpt.get();
            if (fullName != null && !fullName.isBlank()) {
                customer.setName(fullName);
            }
            if (phone != null && !phone.isBlank()) {
                customer.setPhone(phone);
            }
            if (fullAddress.length() > 0) {
                customer.setAddress(fullAddress.toString());
            }
        } else {
            customer = com.restaurant.pos.purchasing.domain.Customer.builder()
                    .name((fullName != null && !fullName.isBlank()) ? fullName : normalizedEmail.split("@")[0])
                    .email(normalizedEmail)
                    .phone(phone)
                    .address(fullAddress.length() > 0 ? fullAddress.toString() : null)
                    .customerCategory("REGULAR")
                    .isactive("Y")
                    .build();
            customer.setClientId(effectiveClientId);
            customer.setOrgId(null);
        }

        customer = customerRepository.save(customer);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("customerId", customer.getId());
        result.put("email", customer.getEmail());
        result.put("name", customer.getName());
        result.put("phone", customer.getPhone());
        result.put("address", customer.getAddress());
        return result;
    }

    /**
     * Resolves a product a delivery customer may order. The channel is fixed by this endpoint
     * (never taken from the client), so products hidden on DELIVERY are rejected even when a
     * request is hand-crafted. Package-private for tests.
     */
    private static Object variantIdOf(Map<String, Object> cartItem) {
        return cartItem.get("variantId") != null ? cartItem.get("variantId") : cartItem.get("variant_id");
    }

    Optional<Product> findDeliverableProduct(UUID productId, UUID clientId, UUID orgId) {
        return productRepository.findWithCategoryById(productId)
                .filter(p -> clientId.equals(p.getClientId()))
                .filter(p -> orgId == null || p.getOrgId() == null || new UUID(0L, 0L).equals(p.getOrgId()) || orgId.equals(p.getOrgId()))
                .filter(Product::isActive)
                .filter(Product::isAvailable)
                .filter(p -> p.isVisibleOn(ProductChannel.DELIVERY));
    }

    private String normalizePhone(String phone) {
        if (phone == null) return null;
        String normalized = phone.trim().replaceAll("[\\s()\\-]", "");
        return normalized.isBlank() ? null : normalized;
    }

    private void validateSubscription(UUID clientId, UUID orgId) {
        if (clientId == null) {
            throw new BusinessException("Client ID is required");
        }
        Client client = clientRepository.findById(clientId).orElse(null);
        Organization org = orgId != null ? organizationRepository.findById(orgId).orElse(null) : null;
        
        boolean clientActive = client != null && ("ACTIVE".equalsIgnoreCase(client.getSubscriptionStatus()) || "TRIAL".equalsIgnoreCase(client.getSubscriptionStatus()));
        boolean orgActive = org != null && ("ACTIVE".equalsIgnoreCase(org.getSubscriptionStatus()) || "TRIAL".equalsIgnoreCase(org.getSubscriptionStatus()));

        if (!clientActive && !orgActive) {
            throw new BusinessException("Restaurant subscription is inactive.");
        }
    }

    private UUID parseOrgId(String orgIdStr) {
        if (orgIdStr == null || orgIdStr.isBlank() || "null".equalsIgnoreCase(orgIdStr)) {
            return null;
        }
        try {
            return UUID.fromString(orgIdStr.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private String buildDescription(String email, String name, String phone, String address, String note) {
        StringBuilder sb = new StringBuilder();
        if (!name.isBlank())    sb.append("Cust: ").append(name).append(" | ");
        if (!email.isBlank())   sb.append("Email: ").append(email).append(" | ");
        if (!phone.isBlank())   sb.append("Phone: ").append(phone).append(" | ");
        if (!address.isBlank()) sb.append("Addr: ").append(address).append(" | ");
        if (!note.isBlank())    sb.append("Note: ").append(note).append(" | ");

        String res = sb.toString();
        if (res.endsWith(" | ")) {
            res = res.substring(0, res.length() - 3);
        }
        return res;
    }

    private BigDecimal calculateOrderTotal(UUID clientId, UUID orgUuid, List<Map<String, Object>> items, ConfigurationDto config) {
        boolean gstEnabled = config != null && config.isTaxEnabled();
        boolean pricesIncludeTax = config != null && config.isPricesIncludeTax();
        int decimalPlaces = (config != null && config.getCurrencyDecimalPlaces() != null) ? config.getCurrencyDecimalPlaces() : 2;

        BigDecimal baseRate = BigDecimal.ZERO;
        List<Map<String, Object>> taxRatesList = new ArrayList<>();
        String defaultTaxId = config != null ? config.getTaxDefaultId() : null;

        if (config != null && config.getTaxRates() != null) {
            for (Object rateObj : config.getTaxRates()) {
                if (rateObj instanceof Map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> rateMap = (Map<String, Object>) rateObj;
                    taxRatesList.add(rateMap);
                }
            }
        }

        if (gstEnabled && !taxRatesList.isEmpty()) {
            Map<String, Object> defaultRateMap = null;
            if (defaultTaxId != null) {
                defaultRateMap = taxRatesList.stream()
                        .filter(r -> defaultTaxId.equals(String.valueOf(r.get("id"))))
                        .findFirst().orElse(null);
            }
            if (defaultRateMap == null) {
                defaultRateMap = taxRatesList.get(0);
            }
            if (defaultRateMap != null && defaultRateMap.get("value") != null) {
                try {
                    baseRate = new BigDecimal(String.valueOf(defaultRateMap.get("value")));
                } catch (Exception ignored) {}
            }
        }

        BigDecimal grandTotal = BigDecimal.ZERO;
        for (Map<String, Object> cartItem : items) {
            String rawProdId = String.valueOf(cartItem.get("productId"));
            if (rawProdId.contains("_var_")) {
                rawProdId = rawProdId.substring(0, rawProdId.indexOf("_var_"));
            }
            UUID productId = UUID.fromString(rawProdId);
            int qty = ((Number) cartItem.get("quantity")).intValue();

            Optional<Product> productOpt = findDeliverableProduct(productId, clientId, orgUuid);

            if (productOpt.isEmpty()) {
                throw new BusinessException("Invalid or unavailable item: " + productId);
            }

            Product p = productOpt.get();
            com.restaurant.pos.product.service.PublicPricing.requirePositiveQuantity(qty);
            BigDecimal faceUnit = com.restaurant.pos.product.service.PublicPricing.price(p, variantIdOf(cartItem)).unitPrice();

            BigDecimal quantity = BigDecimal.valueOf(qty);
            BigDecimal grossLineAmount = faceUnit.multiply(quantity);

            boolean isPackaged = p.isPackagedGood();
            BigDecimal rate = BigDecimal.ZERO;
            if (gstEnabled) {
                rate = isPackaged ? (p.getTaxRate() != null ? p.getTaxRate() : baseRate) : baseRate;
            }

            boolean isInclusive = gstEnabled && (isPackaged || pricesIncludeTax);
            BigDecimal lineTotal;

            if (isInclusive && rate.compareTo(BigDecimal.ZERO) > 0) {
                lineTotal = grossLineAmount.setScale(decimalPlaces, RoundingMode.HALF_UP);
            } else {
                BigDecimal taxable = grossLineAmount.setScale(decimalPlaces, RoundingMode.HALF_UP);
                BigDecimal tax = taxable.multiply(rate.divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_UP)).setScale(decimalPlaces, RoundingMode.HALF_UP);
                lineTotal = taxable.add(tax);
            }

            grandTotal = grandTotal.add(lineTotal);
        }
        return grandTotal;
    }

    private boolean isKitchenPrintStatus(String status) {
        return "CONFIRMED".equalsIgnoreCase(status)
                || "IN_PROGRESS".equalsIgnoreCase(status)
                || "KITCHEN".equalsIgnoreCase(status)
                || "PENDING".equalsIgnoreCase(status);
    }

    private double haversineDistanceKm(double lat1, double lon1, double lat2, double lon2) {
        final int R = 6371; // Radius of the earth in km
        double latDistance = Math.toRadians(lat2 - lat1);
        double lonDistance = Math.toRadians(lon2 - lon1);
        double a = Math.sin(latDistance / 2) * Math.sin(latDistance / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(lonDistance / 2) * Math.sin(lonDistance / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return R * c;
    }
}
