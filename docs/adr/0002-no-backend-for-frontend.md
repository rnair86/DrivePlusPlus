# No backend-for-frontend

The apps call the services through Traefik on their own origin, combine data in the browser and hold the access token in memory. A backend-for-frontend would give screen-shaped responses and keep tokens on the server, but it is another service to run and it would not supply the data the services lack; revisit if a screen needs more calls than is practical.

Details: [front-end system design](../system-design/front-end-system-design.md).
