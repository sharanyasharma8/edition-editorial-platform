FROM python:3.12-slim
WORKDIR /app
COPY services/ai/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir -r requirements.txt
COPY services/ai/app ./app
COPY src/data/articles.json ./content/articles.json
# The container is always treated as a production service. Missing internal
# authentication must fail closed even when no deployment variable is set.
ENV NODE_ENV=production PYTHONUNBUFFERED=1
EXPOSE 8001
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8001"]
