# DPP-84 evidence @ 8cc14d7e9bbd199c0c0ebc36e3bd87dc44275600

| AC | Claim | Evidence | Result |
|---|---|---|---|
| 1 | No 3.38 left | `git grep '3\.38'` at HEAD returns nothing; live.log: all seven services start "powered by Quarkus 3.40.2.1" | pass |
| 2 | Anonymous gets 401 on the five reads with the api path rule = permit | live-before.log (original resource files: anonymous gets 200, or 404 past auth, on all five); live.log "permit" block (401 on all five); CourseAnonymousReadTest, AvailabilityAnonymousReadTest | pass |
| 3 | Signed-in callers unchanged | live.log signed-in column equals live-before.log; role-less token tests; existing security tests | pass |
| 4 | CI and E2E pass | E2E run 51117576191 on this commit; CI runs when the PR is opened (the workflow reviews before the PR); E2E passed on attempt 2, attempt 1 failed with Maven Central HTTP 429 before compiling | E2E pass, CI pending |

Gates: full-gates.log (spotlessCheck test quarkusBuild: 815 tests, 0 failed) at baff436; rename-gates.log (course, appointment tests and quarkusBuild) after the test-profile rename, the only change since. frontend-gates.log: gen:api, lint, typecheck, test (89), build.
live.sh boots built jars on spare ports with relay, cleanup and scheduler off; it does not exercise Docker images (E2E covers those).
Upgrade side effect: hardening-old-bounds.log shows the previous hardening assertion failing at PT7.01S on 3.40.2.1; hardening-338-baseline.log passed on 3.38.0. amqp-client 5.20.0 -> 5.35.0 makes channel close wait channelRpcTimeout instead of a fixed 10s.
Mutation: removing @Authenticated from CourseResource get or list, BatchResource.listSessions or AvailabilityResource.list made the anonymous test fail (review runs and mutation-get.log).
