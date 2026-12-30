package com.restaurant.pos.product.service;

import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.product.domain.Product;
import com.restaurant.pos.product.domain.ProductVariantMapping;
import com.restaurant.pos.product.domain.VariantOption;
import com.restaurant.pos.product.domain.VariantPricing;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Price of a line ordered from a public menu. It always comes from the catalogue, never from the
 * request, and follows the same rule the menus use to display it: a variant's override price, or the
 * product price plus the option's additional price.
 */
public final class PublicPricing {

    public record Line(BigDecimal unitPrice, String name) {
    }

    private PublicPricing() {
    }

    public static void requirePositiveQuantity(int quantity) {
        if (quantity <= 0) {
            throw new BusinessException("Item quantity must be at least 1");
        }
    }

    public static Line price(Product product, Object variantId) {
        String id = variantId == null ? "" : String.valueOf(variantId).trim();
        if (id.isEmpty()) {
            return new Line(product.getPrice(), product.getName());
        }
        BigDecimal base = product.getPrice() != null ? product.getPrice() : BigDecimal.ZERO;
        List<VariantPricing> pricings = product.getVariantPricings() != null ? product.getVariantPricings() : List.of();
        for (VariantPricing pricing : pricings) {
            VariantOption option = pricing.getVariantOption();
            if (option != null && id.equalsIgnoreCase(String.valueOf(option.getId()))) {
                if (!pricing.isAvailable()) {
                    throw new BusinessException("This option is not available: " + option.getName());
                }
                return line(product, option, pricing.getOverridePrice() != null
                        ? pricing.getOverridePrice() : base.add(additional(option)));
            }
        }
        List<ProductVariantMapping> mappings = product.getVariantMappings() != null ? product.getVariantMappings() : List.of();
        return mappings.stream()
                .map(ProductVariantMapping::getVariantGroup)
                .filter(Objects::nonNull)
                .flatMap(group -> group.getOptions().stream())
                .filter(option -> id.equalsIgnoreCase(String.valueOf(option.getId())))
                .findFirst()
                .map(option -> line(product, option, base.add(additional(option))))
                .orElseThrow(() -> new BusinessException("Invalid option for item: " + product.getName()));
    }

    private static Line line(Product product, VariantOption option, BigDecimal price) {
        return new Line(price, product.getName() + " (" + option.getName() + ")");
    }

    private static BigDecimal additional(VariantOption option) {
        return option.getAdditionalPrice() != null ? option.getAdditionalPrice() : BigDecimal.ZERO;
    }
}
