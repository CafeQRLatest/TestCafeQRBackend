package com.restaurant.pos.order.service;

import com.restaurant.pos.print.service.PrintJobService;
import com.restaurant.pos.common.dto.ConfigurationDto;
import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.common.exception.ResourceNotFoundException;
import com.restaurant.pos.common.service.CurrencyScaleService;
import com.restaurant.pos.common.service.SystemConfigurationService;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.order.domain.BillGroup;
import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.domain.OrderType;
import com.restaurant.pos.order.dto.*;
import com.restaurant.pos.order.dto.OrderSettleRequest.PaymentSplitRequest;
import com.restaurant.pos.order.repository.BillGroupRepository;
import com.restaurant.pos.order.repository.OrderRepository;
import com.restaurant.pos.order.repository.PaymentRepository;
import com.restaurant.pos.push.service.PushNotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Merge bill: one payment for several running orders. The orders are linked, never combined: each
 * is settled on its own, with its own invoice and payment rows, inside one transaction.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BillService {

    private static final int MAX_ORDERS = 20;
    private static final Set<String> CLOSED_STATUSES = Set.of("COMPLETED", "PAID", "CANCELLED", "VOID", "MERGED");
    /** The same tolerance settling one order allows between the amount paid and the total. */
    private static final BigDecimal TOLERANCE = new BigDecimal("0.05");

    private final OrderRepository orderRepository;
    private final OrderService orderService;
    private final BillGroupRepository billGroupRepository;
    private final SystemConfigurationService configurationService;
    private final OrderCalculationService calculationService;
    private final CurrencyScaleService currencyScale;
    private final OrderDtoMapper orderDtoMapper;
    private final PaymentRepository paymentRepository;
    private final PushNotificationService pushNotificationService;
    private final PrintJobService printJobService;

    @Transactional(readOnly = true)
    public BillResponse preview(BillPreviewRequest request) {
        List<UUID> ids = validIds(request == null ? null : request.getOrderIds());
        List<Order> orders = load(ids);
        ensureEligible(orders);
        BigDecimal subtotal = subtotal(orders);
        List<OrderResponseDto> rows = orders.stream().map(orderDtoMapper::toResponseDto).toList();
        BigDecimal total = subtotal;
        BigDecimal discount = request.getDiscountAmount();
        if (discount != null && discount.signum() > 0) {
            // The same arithmetic as settle. It changes the loaded orders, which a read-only transaction never saves.
            int scale = currencyScale.decimalPlaces(TenantContext.getCurrentTenant(), orders.get(0).getOrgId());
            total = discounted(orders, discount, scale).payables().stream()
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        return BillResponse.builder()
                .orders(rows)
                .subtotal(subtotal)
                .roundOffAmount(BigDecimal.ZERO)
                .total(total)
                .payments(List.of())
                .build();
    }

    @Transactional
    public BillResponse settle(BillSettleRequest request) {
        if (request == null) {
            throw new BusinessException("Nothing to settle.");
        }
        List<UUID> ids = validIds(request.getOrderIds());
        // Lock smallest id first so two terminals settling overlapping bills cannot deadlock.
        UUID tenant = TenantContext.getCurrentTenant();
        ids.stream().sorted().forEach(id -> orderRepository.findByIdAndClientIdForUpdate(id, tenant)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found or access denied")));
        List<Order> orders = load(ids);
        ConfigurationDto config = ensureEligible(orders);

        int scale = currencyScale.decimalPlaces(tenant, orders.get(0).getOrgId());
        if (request.getExpectedSubtotal() == null
                || subtotal(orders).subtract(request.getExpectedSubtotal()).abs().compareTo(TOLERANCE) > 0) {
            throw new BusinessException("The orders changed since the bill was shown. Check the bill and try again.");
        }

        boolean credit = "CREDIT".equalsIgnoreCase(request.getPaymentMethod());
        Discounted applied = discounted(orders, request.getDiscountAmount(), scale);
        List<BigDecimal> shares = applied.shares();
        List<BigDecimal> payables = applied.payables();

        BigDecimal net = payables.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal roundOff = credit ? BigDecimal.ZERO : calculationService.roundOffFor(
                net, request.getRoundOffAmount(), request.getRoundOffMode(), false, config)
                .setScale(scale, RoundingMode.HALF_UP);
        int largest = BillAllocator.largestIndex(payables);
        payables.set(largest, payables.get(largest).add(roundOff));
        BigDecimal total = net.add(roundOff);
        if (payables.stream().anyMatch(payable -> payable.signum() <= 0)) {
            throw new BusinessException("The discount or round-off leaves an order at zero. Reduce it, "
                    + "or settle that order on its own.");
        }

        List<List<PaymentSplitRequest>> tenders = credit ? null : tendersFor(request, payables, total);
        List<String> references = references(request);
        BillGroup group = saveGroup(tenant, orders.get(0).getOrgId(), references);
        orders.forEach(order -> {
            order.setBillGroupId(group.getId());
            // Read-only column, filled by the database only on the next load.
            order.setBillNo(group.getBillNo());
        });

        String description = description(request, group.getBillNo(), references);
        for (int i = 0; i < orders.size(); i++) {
            Order order = orders.get(i);
            BigDecimal discount = shares.get(i).signum() > 0 ? order.getTotalDiscountAmount() : null;
            if (credit) {
                completeAsCredit(order, request, discount, description);
            } else {
                settleOne(order, request, discount, description, payables.get(i), tenders.get(i),
                        i == largest ? roundOff : BigDecimal.ZERO);
            }
        }

        notifyAfterCommit(orders.get(0), group.getBillNo(), total);
        log.info("bill_settle billNo={} billGroupId={} orders={} total={} credit={}",
                group.getBillNo(), group.getId(), orders.size(), total, credit);
        return BillResponse.builder()
                .id(group.getId())
                .billNo(group.getBillNo())
                .orders(orders.stream().map(order -> orderDtoMapper.toResponseDto(orderService.getOrder(order.getId()))).toList())
                .subtotal(net)
                .roundOffAmount(roundOff)
                .total(total)
                .payments(payments(orders))
                .build();
    }

    /** A settled bill as it stands now: cancelled orders are listed but not counted. */
    @Transactional(readOnly = true)
    public BillResponse get(UUID billGroupId) {
        UUID tenant = TenantContext.getCurrentTenant();
        UUID activeOrg = TenantContext.getCurrentOrg();
        BillGroup group = billGroupRepository.findByIdAndClientId(billGroupId, tenant)
                .filter(found -> activeOrg == null || activeOrg.equals(found.getOrgId()))
                .orElseThrow(() -> new ResourceNotFoundException("Bill not found or access denied"));
        List<Order> members = orderRepository.findByBillGroupIdAndClientIdOrderByCreatedAtAsc(billGroupId, tenant)
                .stream()
                .filter(order -> !"VOID".equals(upper(order.getOrderStatus())) && order.isActive()
                        && !String.valueOf(order.getOrderNo()).contains("_VOID_"))
                .map(order -> orderService.getOrder(order.getId()))
                .toList();
        List<Order> counted = members.stream()
                .filter(order -> !"CANCELLED".equals(upper(order.getOrderStatus()))).toList();
        BigDecimal roundOff = counted.stream()
                .map(order -> order.getRoundOffAmount() != null ? order.getRoundOffAmount() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal subtotal = subtotal(counted);
        return BillResponse.builder()
                .id(group.getId())
                .billNo(group.getBillNo())
                .orders(members.stream().map(orderDtoMapper::toResponseDto).toList())
                .subtotal(subtotal)
                .roundOffAmount(roundOff)
                .total(subtotal.add(roundOff))
                .payments(payments(counted))
                .build();
    }

    /** Queues the combined bill for the print station: unpaid orders before payment, or a settled bill. */
    @Transactional
    public void print(BillPreviewRequest request) {
        List<Order> orders;
        String billNo = null;
        List<OrderPaymentDto> payments = List.of();
        if (request != null && request.getBillGroupId() != null) {
            BillResponse bill = get(request.getBillGroupId());
            orders = bill.getOrders().stream()
                    .filter(order -> !"CANCELLED".equals(upper(order.getOrderStatus())))
                    .map(order -> orderService.getOrder(order.getId()))
                    .toList();
            billNo = bill.getBillNo();
            payments = bill.getPayments();
        } else {
            orders = load(validIds(request == null ? null : request.getOrderIds()));
            ensureEligible(orders);
        }
        printJobService.enqueueCombinedBill(orders, billNo, payments);
    }

    private record Discounted(List<BigDecimal> shares, List<BigDecimal> payables) {
    }

    /** Splits the bill discount over the orders and recalculates each, as settling does. */
    private Discounted discounted(List<Order> orders, BigDecimal discount, int scale) {
        List<BigDecimal> before = orders.stream()
                .map(order -> orderService.applyBillDiscount(order, BigDecimal.ZERO)).toList();
        List<BigDecimal> shares = BillAllocator.splitDiscount(before, discount, scale);
        List<BigDecimal> payables = new ArrayList<>();
        for (int i = 0; i < orders.size(); i++) {
            payables.add(orderService.applyBillDiscount(orders.get(i), shares.get(i)));
        }
        return new Discounted(shares, payables);
    }

    /** getOrder answers a replaced order with its new revision; a bill must be made of the ids asked for. */
    private List<Order> load(List<UUID> ids) {
        return ids.stream().map(id -> {
            Order order = orderService.getOrder(id);
            if (!id.equals(order.getId())) {
                throw new BusinessException("Order " + order.getOrderNo() + " changed. Reopen Merge bill and try again.");
            }
            return order;
        }).toList();
    }

    private static List<UUID> validIds(List<UUID> ids) {
        if (ids == null || ids.size() < 2 || ids.size() > MAX_ORDERS) {
            throw new BusinessException("Select between 2 and " + MAX_ORDERS + " orders to merge the bill.");
        }
        if (ids.stream().anyMatch(Objects::isNull) || new HashSet<>(ids).size() != ids.size()) {
            throw new BusinessException("The same order was selected twice.");
        }
        return ids;
    }

    /** Returns the branch configuration the checks were made with. */
    private ConfigurationDto ensureEligible(List<Order> orders) {
        UUID activeOrg = TenantContext.getCurrentOrg();
        UUID orgId = activeOrg != null ? activeOrg : orders.get(0).getOrgId();
        ConfigurationDto config = configurationService.getEffectiveConfigurationForBranch(orgId);
        if (config == null || !config.isBillMergeEnabled()) {
            throw new BusinessException("Merge bill is not switched on for this branch.");
        }
        for (Order order : orders) {
            String reason = refusal(order, orgId);
            if (reason != null) {
                throw new BusinessException("Order " + order.getOrderNo() + " " + reason);
            }
        }
        return config;
    }

    private String refusal(Order order, UUID orgId) {
        if (!Objects.equals(orgId, order.getOrgId())) return "belongs to a different branch.";
        if (order.getOrderType() != OrderType.SALE) return "is not a sale order.";
        if (!order.isActive()) return "is no longer active.";
        if (CLOSED_STATUSES.contains(upper(order.getOrderStatus()))) {
            return "is " + order.getOrderStatus().toLowerCase() + "; only running orders can be merged.";
        }
        String payment = upper(order.getPaymentStatus());
        if ("PAID".equals(payment) || "PARTIAL".equals(payment)) return "already has a payment.";
        if (!"DINE_IN".equals(upper(order.getFulfillmentType()))
                || (order.getTableId() == null && order.getTableNumber() == null)) {
            return "is not a table order.";
        }
        if (order.getBillGroupId() != null) return "is already part of a merged bill.";
        if (positive(order.getLoyaltyAmount())) return "has a loyalty discount, which a merged bill cannot carry.";
        if (orderService.hasCarriedSettlements(order)) return "already has payments from Credit Settlements.";
        if (!positive(order.getGrandTotal())) return "has nothing to pay.";
        return null;
    }

    private static List<List<PaymentSplitRequest>> tendersFor(BillSettleRequest request,
            List<BigDecimal> payables, BigDecimal total) {
        BigDecimal paid = request.getAmountPaid();
        if (paid == null || paid.subtract(total).abs().compareTo(TOLERANCE) > 0) {
            throw new BusinessException("The amount paid does not match the bill total of " + total.toPlainString() + ".");
        }
        List<PaymentSplitRequest> tenders = new ArrayList<>();
        if (request.getPaymentSplits() != null) {
            for (PaymentSplitRequest split : request.getPaymentSplits()) {
                if (positive(split.getAmount())) {
                    PaymentSplitRequest copy = new PaymentSplitRequest();
                    copy.setPaymentMethod(split.getPaymentMethod());
                    copy.setAmount(split.getAmount());
                    tenders.add(copy);
                }
            }
        }
        if (tenders.isEmpty()) {
            PaymentSplitRequest only = new PaymentSplitRequest();
            only.setPaymentMethod(request.getPaymentMethod() == null ? "CASH" : request.getPaymentMethod());
            only.setAmount(total);
            tenders.add(only);
        } else {
            // The dialog's rounding can differ from the server's by a fraction of the tolerance.
            BigDecimal tendered = tenders.stream().map(PaymentSplitRequest::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal gap = total.subtract(tendered);
            if (gap.abs().compareTo(TOLERANCE) > 0) {
                throw new BusinessException("The payments must add up to the bill total.");
            }
            PaymentSplitRequest last = tenders.get(tenders.size() - 1);
            last.setAmount(last.getAmount().add(gap));
        }
        return BillAllocator.fillTenders(payables, tenders);
    }

    private void settleOne(Order order, BillSettleRequest request, BigDecimal discount, String description,
            BigDecimal payable, List<PaymentSplitRequest> splits, BigDecimal roundOff) {
        OrderSettleRequest settle = new OrderSettleRequest();
        if (splits.size() > 1) {
            settle.setPaymentMethod("MIXED");
            settle.setPaymentSplits(splits);
        } else {
            settle.setPaymentMethod(splits.get(0).getPaymentMethod());
        }
        settle.setAmountPaid(payable);
        settle.setDiscountAmount(discount);
        settle.setRoundOffAmount(roundOff);
        settle.setRoundOffMode(request.getRoundOffMode());
        settle.setRoundOffFixed(true);
        settle.setDescription(description);
        settle.setCustomerId(request.getCustomerId());
        settle.setCustomerName(request.getCustomerName());
        settle.setCustomerPhone(request.getCustomerPhone());
        settle.setConfirmStockWarning(request.getConfirmStockWarning());
        settle.setSkipAutoPrintKinds(List.of("bill"));
        settle.setDeferWhatsAppDispatch(true);
        settle.setSuppressNotifications(true);
        orderService.settleOrder(order.getId(), settle);
    }

    private void completeAsCredit(Order order, BillSettleRequest request, BigDecimal discount, String description) {
        if (request.getCustomerId() != null) {
            order.setCustomerId(request.getCustomerId());
        }
        OrderCreditCompletionRequest credit = new OrderCreditCompletionRequest();
        credit.setCreditCustomerId(request.getCreditCustomerId());
        credit.setDiscountAmount(discount);
        credit.setDescription(description);
        credit.setConfirmStockWarning(request.getConfirmStockWarning());
        credit.setSkipAutoPrintKinds(List.of("bill"));
        credit.setDeferWhatsAppDispatch(true);
        credit.setSuppressNotifications(true);
        orderService.completeCreditOrder(order.getId(), credit);
    }

    private BillGroup saveGroup(UUID clientId, UUID orgId, List<String> references) {
        UUID id = UUID.randomUUID();
        String billNo = "MB-" + LocalDate.now().format(DateTimeFormatter.ofPattern("yyMMdd")) + "-"
                + id.toString().substring(0, 6).toUpperCase();
        return billGroupRepository.save(BillGroup.builder()
                .id(id)
                .clientId(clientId)
                .orgId(orgId)
                .billNo(billNo)
                .tenderReferences(references.isEmpty() ? null : String.join(", ", references))
                .build());
    }

    private static List<String> references(BillSettleRequest request) {
        List<String> references = new ArrayList<>();
        if (request.getPaymentSplits() != null) {
            request.getPaymentSplits().stream()
                    .filter(split -> split.getReferenceNo() != null && !split.getReferenceNo().isBlank())
                    .forEach(split -> references.add(split.getPaymentMethod() + " " + split.getReferenceNo().trim()));
        }
        if (references.isEmpty() && request.getReferenceNo() != null && !request.getReferenceNo().isBlank()) {
            references.add(request.getReferenceNo().trim());
        }
        return references;
    }

    private static String description(BillSettleRequest request, String billNo, List<String> references) {
        List<String> parts = new ArrayList<>();
        if (request.getDescription() != null && !request.getDescription().isBlank()) {
            parts.add(request.getDescription().trim());
        }
        parts.add("Merged bill " + billNo);
        if (!references.isEmpty()) {
            parts.add("Ref: " + String.join(", ", references));
        }
        return String.join(" | ", parts);
    }

    private List<OrderPaymentDto> payments(List<Order> orders) {
        return orders.stream()
                .flatMap(order -> paymentRepository.findByOrderId(order.getId()).stream())
                .filter(payment -> payment.getSourceOperationId() == null
                        || !payment.getSourceOperationId().contains("_VOID_"))
                .map(payment -> OrderPaymentDto.builder()
                        .paymentId(payment.getId())
                        .referenceNo(payment.getReferenceNo())
                        .paymentDate(payment.getPaymentDate())
                        .amount(payment.getAmountPaid())
                        .paymentMethod(payment.getPaymentMethod())
                        .build())
                .collect(Collectors.toList());
    }

    private static BigDecimal subtotal(List<Order> orders) {
        return orders.stream()
                .map(order -> order.getGrandTotal()
                        .subtract(order.getRoundOffAmount() != null ? order.getRoundOffAmount() : BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** One push for the bill, sent only once the whole bill is saved. */
    private void notifyAfterCommit(Order first, String billNo, BigDecimal total) {
        Order summary = Order.builder()
                .id(first.getId())
                .orderNo(billNo)
                .grandTotal(total)
                .lines(new ArrayList<>())
                .build();
        summary.setClientId(first.getClientId());
        summary.setOrgId(first.getOrgId());
        Runnable send = () -> {
            try {
                pushNotificationService.sendOrderSettledPush(summary);
            } catch (Exception ex) {
                log.warn("Failed to send push notification for bill {}", billNo, ex);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }

    private static boolean positive(BigDecimal value) {
        return value != null && value.signum() > 0;
    }

    private static String upper(String value) {
        return value == null ? "" : value.trim().toUpperCase();
    }
}
