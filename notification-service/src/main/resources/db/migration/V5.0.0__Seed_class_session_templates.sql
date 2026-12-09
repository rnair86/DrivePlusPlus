INSERT INTO templates (id, event_type, channel, subject_template, body_template) VALUES
    (gen_random_uuid(), 'CLASS_SESSION_SCHEDULED', 'EMAIL', 'Class scheduled', 'Hi {{recipient}}, a class is scheduled for {{sessionDate}} from {{startTime}} to {{endTime}}.'),
    (gen_random_uuid(), 'CLASS_SESSION_RESCHEDULED', 'EMAIL', 'Class rescheduled', 'Hi {{recipient}}, a class moved from {{oldDate}} {{oldStartTime}}-{{oldEndTime}} to {{newDate}} {{newStartTime}}-{{newEndTime}}.'),
    (gen_random_uuid(), 'CLASS_SESSION_CANCELLED', 'EMAIL', 'Class cancelled', 'Hi {{recipient}}, the class on {{sessionDate}} from {{startTime}} to {{endTime}} was cancelled.')
ON CONFLICT (event_type, channel) DO NOTHING;
