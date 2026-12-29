# Deployment guide

```mermaid
flowchart TB
 Client --> ALB[TLS load balancer]
 ALB --> Nginx
 Nginx --> A[API replicas]
 A --> P[(Private PostgreSQL)]
 W[Worker replicas] --> P
 W --> F[Egress firewall]
 F --> Providers
 Secrets --> A
 Secrets --> W
```

### Local operation

Compose generates secrets into named volumes. PostgreSQL data persists in data. Keep keys for credential recovery. Web binds 127.0.0.1:8098. Mailpit binds 127.0.0.1:8026. PostgreSQL, mock and Java containers have no published ports. The web server may start before Flyway completes. Readiness can be checked inside the network at /actuator/health. Use `docker compose logs -f api worker` to diagnose startup.

Run `docker compose -f docker-compose.yml -f infrastructure/replicas.yml up -d --build` to use the optional load-balanced configuration. Run `docker compose --profile observe up -d` for Prometheus and Grafana. Grafana listens on loopback port 3010 with a generated admin password in /run/forge/GRAFANA_PASSWORD in its container. Use a secure operator session to retrieve it. Prometheus uses a separate generated bearer token and the provisioned Grafana data source. Explore JVM, HTTP, HikariCP and forge metrics there. The optional scale profile starts isolated Redis and RabbitMQ services only.

### Local production policy check

See [testing](TESTING.md) for the isolated TLS lab. The locked override runs --migrate-only before applying infrastructure/runtime.sql. The API and worker run with Flyway disabled, restricted database privileges, read-only filesystems, temporary /tmp, dropped capabilities and no external route. Only the web proxy publishes a TLS port. The generated certificate is for local testing.

### AWS deployment plan

1. Build both images in CI, scan them and store approved digests in private ECR repositories. Deploy the API and worker as separate ECS services in private subnets. Use the same Java image with SPRING_PROFILES_ACTIVE set to api,production or worker,production. Do not enable demo. Use a private API service address in the Nginx upstream.
2. Use a private encrypted RDS PostgreSQL cluster, backups and point-in-time recovery. Configure DB_URL and SPRING_DATASOURCE_USERNAME for the restricted runtime role. Apply migrations and grants separately. Disable runtime Flyway and mount the three [required files](SECURITY.md) read-only. Supply MASTER_KEY, KEY_ID and external connector configuration through a managed secret service. Keep SECURE_COOKIES enabled.
3. Terminate TLS with ACM at the ALB. Preserve same-origin API access. Restrict security groups to ALB to Nginx, Nginx to API and application to RDS. Isolate the worker management port. Allow only approved provider egress and a distinct connector database. Configure shared request limits, durable audit export and alarms for queue age and failures.
4. Run migrations and smoke checks in a staging environment. Roll API replicas and drain workers before termination. Revalidate credentials and scheduled occurrences after a restore. Use a backward-compatible image rollback or restore a tested snapshot. No AWS infrastructure was provisioned.

### Local monitoring and patch checks

The locked profile uses the Java 21 Alpine runtime and an Alpine Nginx image. Their build steps install available package upgrades. Rebuild with fresh base images and without cached package layers when applying operating system updates. Scan the resulting images before promoting them. The isolated lab exposes Grafana on loopback port 18310 only when the observe profile runs. The supplied alert rules evaluate in Prometheus. No notification destination is configured.
