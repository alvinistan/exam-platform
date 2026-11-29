# PostgreSQL 16 on Alpine with the pgvector extension (AI extension Phase 2, ADR-018).
#
# Why not the official pgvector/pgvector image: it is Debian-based, and the live database volume was created by
# postgres:16-alpine. Text sort order (collation) differs between Alpine (musl) and Debian (glibc), so moving the
# data folder across can silently break text indexes. Building pgvector onto the same Alpine base keeps the volume
# exactly as it is.
#
# Build (Docker Compose does this):  docker build -f infra/docker/postgres.Dockerfile -t leenex/postgres:16-pgvector .
FROM postgres:16-alpine AS build

ARG PGVECTOR_VERSION=0.8.1
# The commit the v0.8.1 tag points to; the build stops if the tag ever points somewhere else.
ARG PGVECTOR_COMMIT=778dacf20c07caf904557a88705142631818d8cb

# with_llvm=no: skip the JIT bitcode, which needs the exact clang version PostgreSQL was built with.
# OPTFLAGS="": no -march=native, so the image runs on any x86-64 or arm64 machine, not only the one that built it.
RUN set -eux; \
    apk add --no-cache --virtual .pgvector-build git build-base; \
    git clone --quiet --depth 1 --branch "v${PGVECTOR_VERSION}" https://github.com/pgvector/pgvector.git /tmp/pgvector; \
    test "$(git -C /tmp/pgvector rev-parse HEAD)" = "${PGVECTOR_COMMIT}"; \
    make -C /tmp/pgvector OPTFLAGS="" with_llvm=no; \
    make -C /tmp/pgvector OPTFLAGS="" with_llvm=no install; \
    rm -rf /tmp/pgvector; \
    apk del .pgvector-build; \
    test -f "$(pg_config --sharedir)/extension/vector.control"

# Security fixes (CI's image scan):
# - apk upgrade: the base image's Alpine packages (e.g. libxml2) can lag behind their fixed versions.
# - The upstream gosu binary is built with an old Go version with known CRITICAL issues. Alpine's su-exec (plain C)
#   does the same job with the same command line, so a two-line script calling it takes gosu's place.
RUN set -eux; \
    apk upgrade --no-cache; \
    apk add --no-cache su-exec; \
    rm -f /usr/local/bin/gosu; \
    printf '#!/bin/sh\nexec su-exec "$@"\n' > /usr/local/bin/gosu; \
    chmod 755 /usr/local/bin/gosu

# One flat layer: the finished filesystem only. Deleting a file in a later layer leaves it inside the base layer, where
# image scanners still find it (the old gosu did exactly that), so nothing of the base layers is kept as a layer.
FROM scratch
COPY --from=build / /

# The official image's settings (docker-library/postgres 16/alpine Dockerfile).
ENV PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    LANG=en_US.utf8 \
    PG_MAJOR=16 \
    PGDATA=/var/lib/postgresql/data
VOLUME /var/lib/postgresql/data
ENTRYPOINT ["docker-entrypoint.sh"]
STOPSIGNAL SIGINT
EXPOSE 5432

# Run as the postgres user, never root. The official entrypoint supports this: it skips the root-only step of
# fixing folder ownership. The data folder already belongs to this user (uid 70), on new and existing volumes.
USER postgres
CMD ["postgres"]
