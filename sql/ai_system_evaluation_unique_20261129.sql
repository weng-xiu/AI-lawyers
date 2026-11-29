-- Prevent concurrent submissions from creating more than one evaluation per consultation/user.
-- Run once on existing databases after backing up the database.

DELETE old
FROM ai_user_evaluation old
JOIN ai_user_evaluation keep
  ON keep.consultation_id = old.consultation_id
 AND keep.user_id = old.user_id
 AND keep.evaluation_id > old.evaluation_id;

SET @has_unique = (
  SELECT COUNT(*)
  FROM information_schema.statistics
  WHERE table_schema = DATABASE()
    AND table_name = 'ai_user_evaluation'
    AND index_name = 'uk_eval_consultation_user'
);

SET @ddl = IF(
  @has_unique = 0,
  'ALTER TABLE ai_user_evaluation ADD UNIQUE KEY uk_eval_consultation_user (consultation_id, user_id)',
  'SELECT 1'
);
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
