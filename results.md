| Scenario | Expected | Observed | Status |
|---|---|---|---|
| auth: anonymous create course | 401 | 401 | pass |
| auth: student create course | 403 | 403 | pass |
| course: create | 201 | 201 | pass |
| course: get | 200 | 200 | pass |
| course: list | 200 | 200 | pass |
| course: update | 200 | 200 | pass |
| course: update persisted | Proof 2 | Proof 2 | pass |
| course: get missing | 404 | 404 | pass |
| batch: create for missing course | 404 | 404 | pass |
| batch: create | 201 | 201 | pass |
| batch: create second | 201 | 201 | pass |
| batch: list | 200 | 200 | pass |
| enrollment: other student enrolls someone else | 403 | 403 | pass |
| enrollment: self enroll | 201 | 201 | pass |
| enrollment: full batch | 409 | 409 | pass |
| enrollment: list own | 200 | 200 | pass |
| enrollment: other student lists | 403 | 403 | pass |
| session: schedule outside batch range | 422 | 422 | pass |
| session: schedule | 201 | 201 | pass |
| session: list | 200 | 200 | pass |
| session: reschedule via other batch | 404 | 404 | pass |
| session: cancel via other batch | 404 | 404 | pass |
| session: reschedule | 200 | 200 | pass |
| enrollment: other student withdraws | 403 | 403 | pass |
| rollback: batch create | 500 | 500 | pass |
| rollback: enroll | 500 | 500 | pass |
| rollback: withdraw | 500 | 500 | pass |
| rollback: schedule | 500 | 500 | pass |
| rollback: reschedule | 500 | 500 | pass |
| rollback: cancel | 500 | 500 | pass |
| rollback: business rows unchanged | 2,ACTIVE,PLANNED 2027-03-11 | 2,ACTIVE,PLANNED 2027-03-11 | pass |
| session: cancel | 204 | 204 | pass |
| session: cancel again | 409 | 409 | pass |
| enrollment: withdraw | 204 | 204 | pass |
| outbox: one row per successful change, none for rejected or rolled back | {'class.batch.created': '2', 'class.session.cancelled': '1', 'class.session.rescheduled': '1', 'class.session.scheduled': '1', 'course.enrollment.created': '1', 'course.enrollment.withdrawn': '1'} | {'class.batch.created': '2', 'class.session.cancelled': '1', 'class.session.rescheduled': '1', 'class.session.scheduled': '1', 'course.enrollment.created': '1', 'course.enrollment.withdrawn': '1'} | pass |