package com.zeti.uba.repository;

import com.zeti.uba.model.entity.AnalysisJobHistory;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisJobHistoryRepository extends JpaRepository<AnalysisJobHistory, Long> {
}
