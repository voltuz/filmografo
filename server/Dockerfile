FROM python:3.13-slim-trixie

# ffprobe is the only media tool in this image. The ffmpeg binary is removed on purpose:
# the server never decodes, remuxes or transcodes. It only reads stream info and sends original bytes.
RUN apt-get update \
 && apt-get install -y --no-install-recommends ffmpeg \
 && rm -f /usr/bin/ffmpeg \
 && rm -rf /var/lib/apt/lists/*

WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY app ./app

ENV PYTHONUNBUFFERED=1 FILMOGRAFO_DATA=/data
EXPOSE 8484
HEALTHCHECK --interval=60s --timeout=5s CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8484/api/ping', timeout=4)"
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8484", "--no-access-log", "--timeout-keep-alive", "75"]
