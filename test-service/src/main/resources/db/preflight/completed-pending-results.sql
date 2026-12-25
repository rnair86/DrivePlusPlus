-- Read-only. Completed tests still carrying a pending result from before final-only validation.
-- Resolve them by explicit review; this report never updates or deletes test rows.
-- psql "postgresql://test@localhost:11432/test" -f test-service/src/main/resources/db/preflight/completed-pending-results.sql
SELECT id::text AS id, student_id, scheduled_at, status, result
FROM test_schedules
WHERE status = 'COMPLETED' AND result = 'PENDING'
ORDER BY scheduled_at;
