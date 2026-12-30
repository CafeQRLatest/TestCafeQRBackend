package com.restaurant.pos.costing.api;

import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.costing.query.CostDetailReportService;
import com.restaurant.pos.costing.query.CostingQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class CostingQueryControllerTest {

    private final CostingQueryService queries = mock(CostingQueryService.class);
    private final CostDetailReportService reports = mock(CostDetailReportService.class);
    private final CostingQueryController controller = new CostingQueryController(queries, reports);

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void anotherBranchCannotBeReadWhileABranchIsSelected() {
        TenantContext.setCurrentOrg(UUID.randomUUID());
        UUID other = UUID.randomUUID();

        assertThatThrownBy(() -> controller.getCostDetail(UUID.randomUUID(), null, null, null, null, other))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> controller.getProductCost(UUID.randomUUID(), other))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(queries, reports);
    }
}
