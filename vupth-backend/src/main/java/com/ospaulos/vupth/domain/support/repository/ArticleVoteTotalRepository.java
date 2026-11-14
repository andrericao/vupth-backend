package com.ospaulos.vupth.domain.support.repository;

import com.ospaulos.vupth.domain.support.model.ArticleVoteTotal;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ArticleVoteTotalRepository extends JpaRepository<ArticleVoteTotal, String> {
}
