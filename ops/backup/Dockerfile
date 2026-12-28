FROM postgres:18-trixie
RUN apt-get update && apt-get install -y --no-install-recommends age awscli ca-certificates \
    && rm -rf /var/lib/apt/lists/*
COPY backup.sh /backup.sh
USER postgres
ENTRYPOINT ["/bin/bash", "/backup.sh"]
