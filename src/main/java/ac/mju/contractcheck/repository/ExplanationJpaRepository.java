package ac.mju.contractcheck.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** 소유자 확인은 explanations.clause_id → clauses.contract_id → contracts.user_id로 한다. */
interface ExplanationJpaRepository extends JpaRepository<ExplanationEntity, Long> {

    @Query("select e from ExplanationEntity e where e.id = :id and e.clauseId in "
            + "(select c.id from ClauseEntity c where c.contractId in "
            + "(select k.id from ContractEntity k where k.userId = :userId))")
    Optional<ExplanationEntity> findOwned(@Param("id") Long id, @Param("userId") Long userId);

    long countByClauseId(Long clauseId);

    /** 행마다 [조항 ID, 그 조항의 가장 큰 설명 ID]. 남의 조항은 나오지 않는다. */
    @Query("select e.clauseId, max(e.id) from ExplanationEntity e where e.clauseId in :clauseIds and e.clauseId in "
            + "(select c.id from ClauseEntity c where c.contractId in "
            + "(select k.id from ContractEntity k where k.userId = :userId)) group by e.clauseId")
    List<Object[]> findLatestIds(@Param("clauseIds") Collection<Long> clauseIds, @Param("userId") Long userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ExplanationEntity e where e.clauseId in "
            + "(select c.id from ClauseEntity c where c.contractId in "
            + "(select k.id from ContractEntity k where k.userId = :userId))")
    void deleteAllByUserId(@Param("userId") Long userId);
}
