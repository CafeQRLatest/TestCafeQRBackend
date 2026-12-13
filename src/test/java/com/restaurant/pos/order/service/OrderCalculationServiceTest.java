package com.restaurant.pos.order.service;

import com.restaurant.pos.common.dto.ConfigurationDto;
import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.order.dto.CalculatedLine;
import com.restaurant.pos.order.dto.CalculationLineRequest;
import com.restaurant.pos.order.dto.CalculationRequest;
import com.restaurant.pos.order.dto.CalculationResult;
import com.restaurant.pos.order.domain.TaxType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderCalculationServiceTest {

    private OrderCalculationService calculationService;

    @BeforeEach
    void setUp() {
        calculationService = new OrderCalculationService();
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-01  Pure NONE (GST off), no discount
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc01_pureExclusiveNoDiscountNoGst() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(false)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(new BigDecimal("2.00"))
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("5.00"))
                .taxType("EXCLUSIVE")
                .lineDiscountType("AMOUNT")
                .lineDiscountValue(BigDecimal.ZERO)
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .orderDiscountType("AMOUNT")
                .orderDiscountValue(BigDecimal.ZERO)
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        // GST disabled → taxType = NONE, rate=0, gross face = base × 1 = 200
        assertThat(result.getGrossAmount()).isEqualByComparingTo("200.00");
        assertThat(result.getTaxableAmount()).isEqualByComparingTo("200.00");
        assertThat(result.getTotalTax()).isEqualByComparingTo("0.00");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("200.00");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-02  EXCLUSIVE, GST 18%, no discount
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc02_pureExclusiveGstNoDiscount() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(new BigDecimal("2.00"))
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("EXCLUSIVE")
                .lineDiscountType("AMOUNT")
                .lineDiscountValue(BigDecimal.ZERO)
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .orderDiscountType("AMOUNT")
                .orderDiscountValue(BigDecimal.ZERO)
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        // grossFaceAmount = base × (1 + 18%) = 200 × 1.18 = 236
        assertThat(result.getGrossAmount()).isEqualByComparingTo("236.00");
        assertThat(result.getTaxableAmount()).isEqualByComparingTo("200.00");
        assertThat(result.getTotalTax()).isEqualByComparingTo("36.00");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("236.00");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-03  EXCLUSIVE, amount order discount (face pool proportional)
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc03_exclusiveAmountOrderDiscount() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(new BigDecimal("2.00"))
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("EXCLUSIVE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .orderDiscountType("AMOUNT")
                .orderDiscountValue(new BigDecimal("20.00"))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        // EXCLUSIVE: discount 20 is pre-tax. Taxable = 200 - 20 = 180. Tax = 180 × 18% = 32.40. Total = 212.40.
        // Customer-visible (face) discount = 20 × 1.18 = 23.60 (236.00 - 212.40).
        assertThat(result.getGrossAmount()).isEqualByComparingTo("236.00");
        assertThat(result.getTaxableAmount()).isEqualByComparingTo("180.00");
        assertThat(result.getTotalTax()).isEqualByComparingTo("32.40");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("212.40");
        assertThat(result.getOrderDiscountDisplayAmount()).isEqualByComparingTo("23.60");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-03b  EXCLUSIVE 5%: 100 net, 10 discount → 90 + 4.50 = 94.50 (not 95.00)
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc03b_exclusiveFivePercentAmountDiscountIsPreTax() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("5.00"))
                .taxType("EXCLUSIVE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .orderDiscountType("AMOUNT")
                .orderDiscountValue(new BigDecimal("10.00"))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        assertThat(result.getGrossAmount()).isEqualByComparingTo("105.00");
        assertThat(result.getTaxableAmount()).isEqualByComparingTo("90.00");
        assertThat(result.getTotalTax()).isEqualByComparingTo("4.50");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("94.50");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-03c  Packaged (always INCLUSIVE) item: discount comes off the MRP, tax backed out
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc03c_packagedInclusiveAmountDiscountIsOffMrp() {
        // Tax settings say EXCLUSIVE, but a packaged good is always INCLUSIVE.
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("105.00")) // MRP
                .taxRate(new BigDecimal("5.00"))
                .isPackagedGood(true)
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .orderDiscountType("AMOUNT")
                .orderDiscountValue(new BigDecimal("10.00"))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        // MRP 105 - 10 = 95.00; taxable = 95 / 1.05 = 90.48; tax = 4.52.
        assertThat(result.getLines().get(0).getTaxType()).isEqualTo(TaxType.INCLUSIVE);
        assertThat(result.getTaxableAmount()).isEqualByComparingTo("90.48");
        assertThat(result.getTotalTax()).isEqualByComparingTo("4.52");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("95.00");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-04  EXCLUSIVE, percent order discount (direct per-line face percentage)
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc04_exclusivePercentOrderDiscount() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(new BigDecimal("2.00"))
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("EXCLUSIVE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .orderDiscountType("PERCENT")
                .orderDiscountValue(new BigDecimal("10.00"))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        // 10% of face 236 = 23.6.  Ex-tax = 23.6 / 1.18 = 20.
        // Taxable = 200 - 20 = 180.  Tax = 180 × 18% = 32.40.  Total = 212.40.
        assertThat(result.getGrossAmount()).isEqualByComparingTo("236.00");
        assertThat(result.getTaxableAmount()).isEqualByComparingTo("180.00");
        assertThat(result.getTotalTax()).isEqualByComparingTo("32.40");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("212.40");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-05  Mixed EXCLUSIVE + INCLUSIVE, amount order discount
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc05_mixedInclusiveExclusiveAmountOrderDiscount() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line1 = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("EXCLUSIVE")
                .build();

        CalculationLineRequest line2 = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("118.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("INCLUSIVE")
                .isPackagedGood(true)
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line1, line2))
                .orderDiscountType("AMOUNT")
                .orderDiscountValue(new BigDecimal("21.80"))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        // Discount basis: line 1 EXCLUSIVE → ex-tax base 100; line 2 INCLUSIVE → face 118. Pool = 218.
        // Discount 21.80 split by basis: line 1 = 10.00 (pre-tax), line 2 = 11.80 (off MRP).
        //   Line 1: taxable = 100 - 10 = 90.00. tax = 16.20. total = 106.20. face discount = 10 × 1.18 = 11.80.
        //   Line 2: face = 118 - 11.80 = 106.20. taxable = 90.00. tax = 16.20.
        assertThat(result.getGrandTotal()).isEqualByComparingTo("212.40");
        assertThat(result.getLines().get(0).getLineTotal()).isEqualByComparingTo("106.20");
        assertThat(result.getLines().get(0).getTaxAmount()).isEqualByComparingTo("16.20");
        assertThat(result.getLines().get(1).getLineTotal()).isEqualByComparingTo("106.20");
        assertThat(result.getLines().get(1).getTaxAmount()).isEqualByComparingTo("16.20");
        assertThat(result.getLines().get(0).getAllocatedOrderDiscountFace()).isEqualByComparingTo("11.80");
        assertThat(result.getLines().get(1).getAllocatedOrderDiscountFace()).isEqualByComparingTo("11.80");
        assertThat(result.getLines().get(0).getAllocatedOrderDiscountBase()).isEqualByComparingTo("10.00");
        assertThat(result.getLines().get(1).getAllocatedOrderDiscountBase()).isEqualByComparingTo("10.00");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-06  Mixed, percent order discount
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc06_mixedInclusiveExclusivePercentOrderDiscount() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line1 = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("EXCLUSIVE")
                .build();

        CalculationLineRequest line2 = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("118.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("INCLUSIVE")
                .isPackagedGood(true)
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line1, line2))
                .orderDiscountType("PERCENT")
                .orderDiscountValue(new BigDecimal("10.00"))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        // 10% per-line face percentage:
        //   Line 1 (EXCLUSIVE): discFace = 118 × 10% = 11.80. discBase = 11.80/1.18 = 10.00.
        //   taxable = 90.00. tax = 16.20. total = 106.20.
        //   Line 2 (INCLUSIVE): discFace = 118 × 10% = 11.80. faceTotal = 106.20.
        //   taxable = 90.00. tax = 16.20. total = 106.20.
        assertThat(result.getLines().get(0).getLineTotal()).isEqualByComparingTo("106.20");
        assertThat(result.getLines().get(1).getLineTotal()).isEqualByComparingTo("106.20");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("212.40");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-07  Amount discount exceeding eligible total → BusinessException
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc07_amountDiscountExceedingTotalThrows() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("EXCLUSIVE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .orderDiscountType("AMOUNT")
                .orderDiscountValue(new BigDecimal("200.00")) // face pool = 118; 200 > 118
                .build();

        assertThatThrownBy(() -> calculationService.calculate(request, config))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("cannot exceed");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-08  Line discount + order discount combined
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc08_lineDiscountAndOrderDiscountCombined() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("EXCLUSIVE")
                .lineDiscountType("AMOUNT")
                .lineDiscountValue(new BigDecimal("10.00")) // pre-tax discount 10
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .orderDiscountType("AMOUNT")
                .orderDiscountValue(new BigDecimal("9.00")) // pre-tax 9
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        // Line discount 10 (pre-tax): baseAfter = 90.00.
        // Order discount 9 (pre-tax): taxable = 81.00. tax = 81.00 × 18% = 14.58. total = 95.58.
        assertThat(result.getTaxableAmount()).isEqualByComparingTo("81.00");
        assertThat(result.getTotalTax()).isEqualByComparingTo("14.58");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("95.58");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-09  Automatic round-off
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc09_automaticRoundOff() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .roundOffEnabled(true)
                .roundOffMode("automatic")
                .roundOffAutoFactor(BigDecimal.ONE)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.50"))
                .taxRate(BigDecimal.ZERO)
                .taxType("EXCLUSIVE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        assertThat(result.getTotalBeforeRoundOff()).isEqualByComparingTo("100.50");
        assertThat(result.getRoundOffAmount()).isEqualByComparingTo("0.50");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("101.00");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-10  Manual round-off
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc10_manualRoundOff() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .roundOffEnabled(true)
                .roundOffMode("manual")
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.50"))
                .taxRate(BigDecimal.ZERO)
                .taxType("EXCLUSIVE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .requestedRoundOff(new BigDecimal("-0.50"))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        assertThat(result.getTotalBeforeRoundOff()).isEqualByComparingTo("100.50");
        assertThat(result.getRoundOffAmount()).isEqualByComparingTo("-0.50");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("100.00");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-10b  Round-off disabled in config ignores request mode and amount
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc10b_roundOffDisabledIgnoresRequestedRoundOff() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .roundOffEnabled(false)
                .roundOffMode("automatic")
                .roundOffAutoFactor(BigDecimal.ONE)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.50"))
                .taxRate(BigDecimal.ZERO)
                .taxType("EXCLUSIVE")
                .build();

        for (CalculationRequest request : List.of(
                CalculationRequest.builder().lines(List.of(line)).roundOffMode("AUTOMATIC").build(),
                CalculationRequest.builder().lines(List.of(line)).roundOffMode("MANUAL")
                        .requestedRoundOff(new BigDecimal("-0.50")).build(),
                CalculationRequest.builder().lines(List.of(line))
                        .requestedRoundOff(new BigDecimal("0.50")).build())) {
            CalculationResult result = calculationService.calculate(request, config);
            assertThat(result.getRoundOffAmount()).isEqualByComparingTo("0.00");
            assertThat(result.getGrandTotal()).isEqualByComparingTo("100.50");
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-11  Explicit taxType=NONE overrides config
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc11_explicitTaxTypeNoneOverridesConfig() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false) // would normally be EXCLUSIVE
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("NONE") // explicit override
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        assertThat(result.getLines().get(0).getTaxType()).isEqualTo(TaxType.NONE);
        assertThat(result.getTotalTax()).isEqualByComparingTo("0.00");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("100.00");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-12  Invalid taxType string → BusinessException
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc12_invalidTaxTypeThrows() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("BOGUS")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .build();

        assertThatThrownBy(() -> calculationService.calculate(request, config))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Invalid tax type");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-13  Zero-value line is not eligible for order discount
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc13_zeroValueLineNotEligibleForOrderDiscount() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(true)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        CalculationLineRequest paidLine = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("20.00"))
                .taxRate(new BigDecimal("18.00"))
                .taxType("EXCLUSIVE")
                .build();

        // Complimentary / zero-price line
        CalculationLineRequest freeLine = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(BigDecimal.ZERO)
                .taxRate(new BigDecimal("18.00"))
                .taxType("EXCLUSIVE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(paidLine, freeLine))
                .orderDiscountType("AMOUNT")
                .orderDiscountValue(new BigDecimal("20.00")) // = 100% of the ex-tax base of the paid line (face 23.60)
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        // Only paidLine is eligible (face > 0). Entire discount goes to it (pre-tax 20.00 = face 23.60).
        assertThat(result.getLines().get(0).getAllocatedOrderDiscountFace()).isEqualByComparingTo("23.60");
        assertThat(result.getLines().get(1).getAllocatedOrderDiscountFace()).isEqualByComparingTo("0.00");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("0.00");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-14  Manual round-off ≥ 1.00 → BusinessException
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc14_manualRoundOffExceedsLimitThrows() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(false)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .roundOffEnabled(true)
                .roundOffMode("manual")
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(BigDecimal.ZERO)
                .taxType("NONE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .requestedRoundOff(new BigDecimal("1.00")) // = limit, must be < 1
                .build();

        assertThatThrownBy(() -> calculationService.calculate(request, config))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("within");
    }

    @Test
    void tc16_manualRoundOffWithinConfiguredLimitIsApplied() {
        // Dialog allows manual round-off up to the configured limit (default 10.00).
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(false)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .roundOffEnabled(true)
                .roundOffMode("manual")
                .roundOffManualLimit(new BigDecimal("10.00"))
                .build();

        CalculationLineRequest line = CalculationLineRequest.builder()
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(BigDecimal.ZERO)
                .taxType("NONE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .requestedRoundOff(new BigDecimal("-2.50"))
                .build();

        var result = calculationService.calculate(request, config);

        assertThat(result.getRoundOffAmount()).isEqualByComparingTo("-2.50");
        assertThat(result.getGrandTotal()).isEqualByComparingTo("97.50");
    }

    // ─────────────────────────────────────────────────────────────────────────
    // TC-15  clientLineId is preserved through the pipeline
    // ─────────────────────────────────────────────────────────────────────────
    @Test
    void tc15_clientLineIdPreservedInResult() {
        ConfigurationDto config = ConfigurationDto.builder()
                .taxEnabled(false)
                .pricesIncludeTax(false)
                .currencyDecimalPlaces(2)
                .build();

        UUID cid = UUID.randomUUID();
        CalculationLineRequest line = CalculationLineRequest.builder()
                .clientLineId(cid)
                .productId(UUID.randomUUID())
                .quantity(BigDecimal.ONE)
                .unitPrice(new BigDecimal("100.00"))
                .taxRate(BigDecimal.ZERO)
                .taxType("NONE")
                .build();

        CalculationRequest request = CalculationRequest.builder()
                .lines(List.of(line))
                .build();

        CalculationResult result = calculationService.calculate(request, config);

        assertThat(result.getLines().get(0).getClientLineId()).isEqualTo(cid);
    }
}
