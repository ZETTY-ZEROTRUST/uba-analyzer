package com.zeti.uba.repository;

import com.zeti.uba.model.entity.AnalysisInput;
import com.zeti.uba.model.entity.AnalysisInputId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AnalysisInputRepository extends JpaRepository<AnalysisInput, AnalysisInputId> {
}
