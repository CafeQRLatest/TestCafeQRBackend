package com.restaurant.pos.order.service;

import com.restaurant.pos.common.dto.ConfigurationDto;
import com.restaurant.pos.common.exception.BusinessException;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class BillServiceTest {

    private OrderRepository orderRepository;
    private OrderService orderService;
    private BillGroupRepository billGroupRepository;
    private SystemConfigurationService configurationService;
    private PushNotificationService pushService;
    private BillService service;
    private ConfigurationDto config;
    private final UUID clientId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentTenant(clientId);
        TenantContext.setCurrentOrg(orgId);
        orderRepository = mock(OrderRepository.class);
        orderService = mock(OrderService.class);
        billGroupRepository = mock(BillGroupRepository.class);
        com.restaurant.pos.sequence.service.DocumentSequenceService sequenceService =
                mock(com.restaurant.pos.sequence.service.DocumentSequenceService.class);
        configurationService = mock(SystemConfigurationService.class);
        pushService = mock(PushNotificationService.class);
        CurrencyScaleService scale = mock(CurrencyScaleService.class);
        when(scale.decimalPlaces(any(), any())).thenReturn(2);
        config = ConfigurationDto.builder().billMergeEnabled(true).roundOffEnabled(true)
                .roundOffMode("DISABLED").roundOffManualLimit(BigDecimal.ONE).currencyDecimalPlaces(2).build();
        when(configurationService.getEffectiveConfigurationForBranch(any())).thenAnswer(i -> config);
        when(billGroupRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        // The mocked order service applies a discount share the way the real one changes the total.
        when(orderService.applyBillDiscount(any(), any())).thenAnswer(i -> {
            Order order = i.getArgument(0);
            BigDecimal share = i.getArgument(1);
            if (share != null && share.signum() > 0) {
                order.setGrandTotal(order.getGrandTotal().subtract(share));
                order.setTotalDiscountAmount(share);
            }
            return order.getGrandTotal();
        });
        OrderDtoMapper mapper = mock(OrderDtoMapper.class);
        when(mapper.toResponseDto(any(Order.class))).thenReturn(new OrderResponseDto());
        service = new BillService(orderRepository, orderService, billGroupRepository, configurationService,
                new OrderCalculationService(), scale, mapper, mock(PaymentRepository.class), pushService, mock(com.restaurant.pos.print.service.PrintJobService.class), sequenceService);
        when(sequenceService.generateNextSequence(com.restaurant.pos.sequence.domain.DocumentType.MERGED_BILL, orgId))
                .thenReturn("MB-2026-0000001-HQ");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private Order order(String orderNo, String total) {
        Order order = Order.builder()
                .id(UUID.randomUUID()).orderNo(orderNo).orderType(OrderType.SALE)
                .orderStatus("KITCHEN").paymentStatus("PENDING").isStockDeducted(true).isactive("Y")
                .fulfillmentType("DINE_IN").tableId(UUID.randomUUID()).tableNumber("T-" + orderNo)
                .grandTotal(new BigDecimal(total)).lines(new ArrayList<>())
                .build();
        order.setClientId(clientId);
        order.setOrgId(orgId);
        when(orderRepository.findByIdAndClientIdForUpdate(order.getId(), clientId)).thenReturn(Optional.of(order));
        when(orderService.getOrder(order.getId())).thenReturn(order);
        return order;
    }

    private static BillPreviewRequest previewOf(Order... orders) {
        BillPreviewRequest request = new BillPreviewRequest();
        request.setOrderIds(Arrays.stream(orders).map(Order::getId).toList());
        return request;
    }

    private static BillSettleRequest settleOf(String subtotal, String paid, Order... orders) {
        BillSettleRequest request = new BillSettleRequest();
        request.setOrderIds(Arrays.stream(orders).map(Order::getId).toList());
        request.setExpectedSubtotal(new BigDecimal(subtotal));
        request.setPaymentMethod("CASH");
        request.setAmountPaid(new BigDecimal(paid));
        return request;
    }

    private static PaymentSplitRequest split(String method, String amount, String reference) {
        PaymentSplitRequest split = new PaymentSplitRequest();
        split.setPaymentMethod(method);
        split.setAmount(new BigDecimal(amount));
        split.setReferenceNo(reference);
        return split;
    }

    private List<OrderSettleRequest> settled(Order... orders) {
        List<OrderSettleRequest> requests = new ArrayList<>();
        for (Order order : orders) {
            ArgumentCaptor<OrderSettleRequest> captor = ArgumentCaptor.forClass(OrderSettleRequest.class);
            verify(orderService).settleOrder(eq(order.getId()), captor.capture());
            requests.add(captor.getValue());
        }
        return requests;
    }

    private UUID existingBill(Order... orders) {
        UUID billId = UUID.randomUUID();
        when(billGroupRepository.findByIdAndClientId(billId, clientId)).thenReturn(Optional.of(
                BillGroup.builder().id(billId).clientId(clientId).orgId(orgId).billNo("MB-1").build()));
        when(orderRepository.findByBillGroupIdAndClientIdOrderByCreatedAtAsc(billId, clientId))
                .thenReturn(List.of(orders));
        return billId;
    }

    @Test
    void getBillExcludesCancelledFromTotalButListsIt() {
        Order kept = order("A", "10");
        Order cancelled = order("B", "25");
        cancelled.setOrderStatus("CANCELLED");

        BillResponse bill = service.get(existingBill(kept, cancelled));

        assertThat(bill.getTotal()).isEqualByComparingTo("10");
        assertThat(bill.getOrders()).hasSize(2);
        assertThat(bill.getBillNo()).isEqualTo("MB-1");
    }

    @Test
    void getBillIgnoresVoidedRevisions() {
        Order current = order("A", "12");
        Order voided = order("A_VOID_0", "10");
        voided.setOrderStatus("VOID");

        BillResponse bill = service.get(existingBill(current, voided));

        assertThat(bill.getTotal()).isEqualByComparingTo("12");
        assertThat(bill.getOrders()).hasSize(1);
    }

    @Test
    void getBillOfAnotherBranchIsNotFound() {
        UUID billId = existingBill(order("A", "10"));
        TenantContext.setCurrentOrg(UUID.randomUUID());

        assertThatThrownBy(() -> service.get(billId)).hasMessageContaining("not found");
    }

    @Test
    void previewSumsGrandTotals() {
        BillResponse bill = service.preview(previewOf(order("A", "100.00"), order("B", "50.50")));

        assertThat(bill.getSubtotal()).isEqualByComparingTo("150.50");
        assertThat(bill.getTotal()).isEqualByComparingTo("150.50");
        assertThat(bill.getId()).isNull();
        verify(billGroupRepository, never()).save(any());
    }

    @Test
    void previewWithADiscountReturnsTheExactPayable() {
        BillPreviewRequest request = previewOf(order("A", "100.00"), order("B", "60.00"));
        request.setDiscountAmount(new BigDecimal("10.00"));

        BillResponse bill = service.preview(request);

        assertThat(bill.getSubtotal()).isEqualByComparingTo("160.00");
        assertThat(bill.getTotal()).isEqualByComparingTo("150.00");
    }

    @Test
    void refusesABillDiscountedToNothing() {
        Order a = order("A", "10.00");
        Order b = order("B", "10.00");
        BillSettleRequest request = settleOf("20.00", "0", a, b);
        request.setDiscountAmount(new BigDecimal("20.00"));

        assertThatThrownBy(() -> service.settle(request))
                .isInstanceOf(BusinessException.class).hasMessageContaining("zero");
        verify(orderService, never()).settleOrder(any(), any());
    }

    @Test
    void refusesAnOrderIdThatHasBeenReplacedByARevision() {
        Order current = order("A", "10");
        UUID oldId = UUID.randomUUID();
        when(orderService.getOrder(oldId)).thenReturn(current);
        BillPreviewRequest request = new BillPreviewRequest();
        request.setOrderIds(List.of(oldId, current.getId()));

        assertThatThrownBy(() -> service.preview(request))
                .isInstanceOf(BusinessException.class).hasMessageContaining("changed");
    }

    @Test
    void rejectsWhenSettingOff() {
        config.setBillMergeEnabled(false);

        assertThatThrownBy(() -> service.preview(previewOf(order("A", "1"), order("B", "1"))))
                .isInstanceOf(BusinessException.class);
    }

    static Stream<Arguments> ineligible() {
        return Stream.<Consumer<Order>>of(
                o -> o.setOrderStatus("COMPLETED"), o -> o.setOrderStatus("CANCELLED"),
                o -> o.setOrderStatus("VOID"), o -> o.setOrderStatus("MERGED"),
                o -> o.setPaymentStatus("PAID"), o -> o.setPaymentStatus("PARTIAL"),
                o -> o.setOrderType(OrderType.PURCHASE), o -> o.setIsactive("N"),
                o -> o.setOrgId(UUID.randomUUID()), o -> o.setBillGroupId(UUID.randomUUID()),
                o -> o.setLoyaltyAmount(BigDecimal.TEN), o -> o.setGrandTotal(BigDecimal.ZERO)
        ).map(Arguments::of);
    }

    @ParameterizedTest
    @MethodSource("ineligible")
    void rejectsIneligibleOrder(Consumer<Order> spoil) {
        Order good = order("A", "10");
        Order bad = order("B-77", "10");
        spoil.accept(bad);

        assertThatThrownBy(() -> service.preview(previewOf(good, bad)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("B-77");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"TAKEAWAY", "DELIVERY"})
    void mergesAnOrderWithoutATableWithATableOrder(String type) {
        Order table = order("A", "10");
        Order other = order("B", "15");
        other.setFulfillmentType(type);
        other.setTableId(null);
        other.setTableNumber(null);

        assertThat(service.preview(previewOf(table, other)).getSubtotal()).isEqualByComparingTo("25");
    }

    @Test
    void rejectsOrderWithCreditSettlementPayments() {
        Order good = order("A", "10");
        Order bad = order("B-77", "10");
        when(orderService.hasCarriedSettlements(bad)).thenReturn(true);

        assertThatThrownBy(() -> service.preview(previewOf(good, bad))).hasMessageContaining("B-77");
    }

    @Test
    void acceptsBilledAndStockDeductedOrders() {
        Order billed = order("A", "10");
        billed.setOrderStatus("BILLED");

        assertThat(service.preview(previewOf(billed, order("B", "10"))).getTotal()).isEqualByComparingTo("20");
    }

    @Test
    void rejectsSingleAndDuplicateIds() {
        Order a = order("A", "10");
        assertThatThrownBy(() -> service.preview(previewOf(a))).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.preview(previewOf(a, a))).isInstanceOf(BusinessException.class);
    }

    @Test
    void locksOrdersInIdOrder() {
        Order a = order("A", "10");
        Order b = order("B", "10");

        service.settle(settleOf("20", "20", a, b));

        List<UUID> sorted = Stream.of(a.getId(), b.getId()).sorted().toList();
        InOrder inOrder = inOrder(orderRepository);
        inOrder.verify(orderRepository).findByIdAndClientIdForUpdate(sorted.get(0), clientId);
        inOrder.verify(orderRepository).findByIdAndClientIdForUpdate(sorted.get(1), clientId);
    }

    @Test
    void rejectsWhenSubtotalChanged() {
        Order a = order("A", "10");
        Order b = order("B", "15");

        assertThatThrownBy(() -> service.settle(settleOf("20", "20", a, b))).hasMessageContaining("changed");
        verify(orderService, never()).settleOrder(any(), any());
    }

    @Test
    void rejectsOrderPaidMeanwhile() {
        Order a = order("A", "10");
        Order b = order("B-77", "10");
        b.setPaymentStatus("PAID");

        assertThatThrownBy(() -> service.settle(settleOf("20", "20", a, b))).hasMessageContaining("B-77");
        verify(orderService, never()).settleOrder(any(), any());
    }

    @Test
    void paymentsSumToTotalWithDiscountAndMixedTender() {
        Order a = order("A", "600");
        Order b = order("B", "400");
        BillSettleRequest request = settleOf("1000", "900", a, b);
        request.setDiscountAmount(new BigDecimal("100"));
        request.setPaymentMethod("MIXED");
        request.setPaymentSplits(List.of(split("CASH", "500", null), split("CARD", "400", "TXN9")));

        service.settle(request);

        List<OrderSettleRequest> requests = settled(a, b);
        assertThat(requests.get(0).getAmountPaid()).isEqualByComparingTo("540");
        assertThat(requests.get(1).getAmountPaid()).isEqualByComparingTo("360");
        assertThat(requests.get(0).getPaymentSplits()).extracting(s -> s.getAmount().intValue()).containsExactly(500, 40);
        assertThat(requests.get(1).getPaymentMethod()).isEqualTo("CARD");
        assertThat(requests.get(1).getPaymentSplits()).isNullOrEmpty();
    }

    @Test
    void roundOffGoesOnlyToLargestOrder() {
        config.setRoundOffMode("AUTOMATIC");
        config.setRoundOffAutoFactor(BigDecimal.ONE);
        Order a = order("A", "60.20");
        Order b = order("B", "39.40");

        service.settle(settleOf("99.60", "100.00", a, b));

        List<OrderSettleRequest> requests = settled(a, b);
        assertThat(requests.get(0).getRoundOffAmount()).isEqualByComparingTo("0.40");
        assertThat(requests.get(1).getRoundOffAmount()).isEqualByComparingTo("0");
        assertThat(requests).allSatisfy(r -> assertThat(r.isRoundOffFixed()).isTrue());
        assertThat(requests.get(0).getAmountPaid()).isEqualByComparingTo("60.60");
    }

    @Test
    void amountPaidNotMatchingTotalThrows() {
        Order a = order("A", "10");
        Order b = order("B", "10");

        assertThatThrownBy(() -> service.settle(settleOf("20", "19", a, b))).isInstanceOf(BusinessException.class);
        verify(orderService, never()).settleOrder(any(), any());
    }

    @Test
    void creditBillCompletesEveryOrderAsCreditWithOneCustomer() {
        Order a = order("A", "10");
        Order b = order("B", "10");
        UUID creditCustomer = UUID.randomUUID();
        BillSettleRequest request = settleOf("20", "0", a, b);
        request.setPaymentMethod("CREDIT");
        request.setCreditCustomerId(creditCustomer);

        service.settle(request);

        ArgumentCaptor<OrderCreditCompletionRequest> captor =
                ArgumentCaptor.forClass(OrderCreditCompletionRequest.class);
        verify(orderService, times(2)).completeCreditOrder(any(), captor.capture());
        assertThat(captor.getAllValues()).allSatisfy(r -> {
            assertThat(r.getCreditCustomerId()).isEqualTo(creditCustomer);
            assertThat(r.isSuppressNotifications()).isTrue();
        });
        verify(orderService, never()).settleOrder(any(), any());
    }

    @Test
    void failureOnSecondOrderPropagatesAndSendsNoPush() {
        Order a = order("A", "10");
        Order b = order("B", "10");
        when(orderService.settleOrder(eq(b.getId()), any())).thenThrow(new BusinessException("boom"));

        assertThatThrownBy(() -> service.settle(settleOf("20", "20", a, b))).hasMessage("boom");
        verifyNoInteractions(pushService);
    }

    @Test
    void sendsOnePushForTheWholeBill() {
        service.settle(settleOf("20", "20", order("A", "10"), order("B", "10")));

        ArgumentCaptor<Order> pushed = ArgumentCaptor.forClass(Order.class);
        verify(pushService).sendOrderSettledPush(pushed.capture());
        assertThat(pushed.getValue().getGrandTotal()).isEqualByComparingTo("20");
        assertThat(pushed.getValue().getOrderNo()).as("numbered by the Merged Bill sequence").isEqualTo("MB-2026-0000001-HQ");
    }

    @Test
    void tenderReferencesStoredOnGroupAndDescriptionNotOnSplits() {
        Order a = order("A", "10");
        Order b = order("B", "10");
        BillSettleRequest request = settleOf("20", "20", a, b);
        request.setPaymentMethod("UPI");
        request.setReferenceNo("TXN123");

        service.settle(request);

        ArgumentCaptor<BillGroup> group = ArgumentCaptor.forClass(BillGroup.class);
        verify(billGroupRepository).save(group.capture());
        assertThat(group.getValue().getTenderReferences()).contains("TXN123");
        assertThat(a.getBillGroupId()).isEqualTo(group.getValue().getId());
        assertThat(b.getBillGroupId()).isEqualTo(group.getValue().getId());
        assertThat(a.getBillNo()).isEqualTo(group.getValue().getBillNo());
        assertThat(b.getBillNo()).isEqualTo(group.getValue().getBillNo());
        assertThat(settled(a, b)).allSatisfy(r -> {
            assertThat(r.getDescription()).contains("TXN123");
            assertThat(r.getSkipAutoPrintKinds()).contains("bill");
            assertThat(r.isSuppressNotifications()).isTrue();
        });
    }
}
