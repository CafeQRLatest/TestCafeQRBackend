package com.restaurant.pos.client.repository;

import com.restaurant.pos.client.domain.Client;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ClientRepository extends JpaRepository<Client, UUID> {
    Optional<Client> findByEmail(String email);
    Optional<Client> findBySlugIgnoreCase(String slug);
    boolean existsBySlugIgnoreCase(String slug);
    boolean existsBySlugIgnoreCaseAndIdNot(String slug, UUID id);
    java.util.Optional<Client> findFirstByPhone(String phone);
    java.util.Optional<Client> findFirstByWhatsappNumber(String whatsappNumber);
    @Query("SELECT c FROM Client c WHERE c.phone = :p OR c.whatsappNumber = :p")
    java.util.List<Client> findAllByAnyPhone(@Param("p") String phone);
    default Optional<Client> findFirstByAnyPhone(String phone) {
        return findAllByAnyPhone(phone).stream().findFirst();
    }

    Optional<Client> findFirstByEmailIgnoreCase(String email);

    Optional<Client> findFirstByAccountTypeIgnoreCase(String accountType);

    List<Client> findAllByAccountTypeIgnoreCase(String accountType);

    @Query("""
            SELECT c FROM Client c
            WHERE UPPER(COALESCE(c.accountType, 'UNPAID')) <> 'COMPANY_LEDGER'
              AND (:includeTest = true OR c.isInternalTest = false)
            ORDER BY c.name ASC
            """)
    List<Client> findFinOpsClients(@Param("includeTest") boolean includeTest);

    @Query("""
            SELECT COUNT(c.id) FROM Client c
            WHERE UPPER(COALESCE(c.accountType, 'UNPAID')) <> 'COMPANY_LEDGER'
              AND c.isInternalTest = true
            """)
    long countInternalTestClients();

    @Query("""
            SELECT COUNT(c.id) FROM Client c
            WHERE UPPER(COALESCE(c.accountType, 'UNPAID')) = 'COMPANY_LEDGER'
            """)
    long countCompanyLedgerClients();

    @Query("""
            SELECT COUNT(c.id) FROM Client c
            WHERE UPPER(COALESCE(c.accountType, 'UNPAID')) = UPPER(:accountType)
              AND (:includeTest = true OR c.isInternalTest = false)
            """)
    long countByAccountType(@Param("accountType") String accountType, @Param("includeTest") boolean includeTest);
}
