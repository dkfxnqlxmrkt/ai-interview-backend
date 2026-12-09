package com.aiinterview.aiinterviewbackend.interview.domain;

/**
 * 종합 리포트의 범주별 점수(각 0~100). {@code interview_reports.category_scores} JSONB와 같은 형태다.
 *
 * @param expertise 직무 전문성
 * @param logic 논리성
 * @param communication 전달력
 * @param attitude 태도·인성
 */
public record CategoryScores(Double expertise, Double logic, Double communication, Double attitude) {}
