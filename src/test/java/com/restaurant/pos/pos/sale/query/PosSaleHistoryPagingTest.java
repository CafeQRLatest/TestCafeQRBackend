package com.restaurant.pos.pos.sale.query;

import com.restaurant.pos.common.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PosSaleHistoryPagingTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    /**
     * The history query orders its own rows. A sort on the Pageable makes Spring Data append a second
     * ORDER BY using an alias it guesses from the SQL, which breaks a query that starts with WITH.
     */
    @Test
    void historyPagingCarriesNoSort() {
        TenantContext.setCurrentTenant(UUID.randomUUID());
        TenantContext.setCurrentOrg(UUID.randomUUID());
        PosSaleProjectionRepository repository = mock(PosSaleProjectionRepository.class);
        PosSaleQueryService service = new PosSaleQueryService(repository, null, null, null, null,
                new com.restaurant.pos.common.service.BranchContextService(), null, null, null, null, null);

        service.getSalesHistory(null, null, 1, 20, null, null, null, null);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findSalesHistorySlice(any(), any(), any(), any(), any(), any(), any(), pageable.capture());
        assertThat(pageable.getValue().getSort().isSorted()).isFalse();
        assertThat(pageable.getValue().getPageNumber()).isEqualTo(1);
    }
}
