-- Gateway overhead from request_logs: total latency minus time spent waiting on the provider.
-- Usage (local docker compose):
--   docker exec -i prahari-postgres-1 psql -U prahari -d prahari -v since="'2026-12-10T00:00:00Z'" < loadtest/overhead.sql
select cache_outcome,
       count(*)                                                                                        as requests,
       round(percentile_cont(0.50) within group (order by latency_ms)::numeric, 1)                     as p50_total_ms,
       round(percentile_cont(0.95) within group (order by latency_ms)::numeric, 1)                     as p95_total_ms,
       round(percentile_cont(0.50) within group (order by latency_ms - coalesce((stage_timings ->> 'provider')::numeric, 0))::numeric, 2) as p50_overhead_ms,
       round(percentile_cont(0.95) within group (order by latency_ms - coalesce((stage_timings ->> 'provider')::numeric, 0))::numeric, 2) as p95_overhead_ms,
       round(percentile_cont(0.99) within group (order by latency_ms - coalesce((stage_timings ->> 'provider')::numeric, 0))::numeric, 2) as p99_overhead_ms
from request_logs
where created_at >= :since::timestamptz
  and http_status = 200
group by cache_outcome
order by cache_outcome;

-- Mean time per pipeline stage (ms).
select key as stage, round(avg(value::numeric), 2) as avg_ms, count(*) as samples
from request_logs, jsonb_each_text(stage_timings)
where created_at >= :since::timestamptz
  and http_status = 200
group by key
order by avg_ms desc;
