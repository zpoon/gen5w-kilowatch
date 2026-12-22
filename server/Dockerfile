# Kilowatch server: the same image self-hosted and on Fly.io. Python standard library only.
FROM python:3.12-slim
RUN useradd --create-home --uid 10001 kilowatch && mkdir /data && chown kilowatch /data
COPY kilowatch_cloud.py /app/kilowatch_cloud.py
USER kilowatch
ENV KW_DB=/data/kilowatch.db KW_PORT=8080 PYTHONUNBUFFERED=1
VOLUME /data
EXPOSE 8080
HEALTHCHECK --interval=60s CMD python3 -c "import urllib.request;urllib.request.urlopen('http://127.0.0.1:8080/healthz')"
CMD ["python3", "/app/kilowatch_cloud.py"]
