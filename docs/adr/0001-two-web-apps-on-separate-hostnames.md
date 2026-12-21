# Two web apps on separate hostnames

Office staff work on desktops and students and instructors on phones, so we build two static apps, `office` and `portal`, rather than one app with role areas or a native mobile app. Each has its own hostname so that each has its own refresh cookie and signing in to one never replaces the other session; production therefore needs two names and certificates.

Details: [front-end system design](../system-design/front-end-system-design.md).
