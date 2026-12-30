# AI Document Assistant 
[![Live Demo](https://img.shields.io/badge/Live-Demo-success?style=for-the-badge)](https://ai-document-assistant.aryan280singh9787.workers.dev/)

A full-stack RAG-based application that allows users to upload PDF documents and ask questions about their content. The application retrieves relevant information from the documents and uses an LLM to generate answers along with source citations.

I built this project to explore how Generative AI can be integrated with backend systems, vector databases and asynchronous job processing.

## Features

- Upload and process PDF documents.
- Ask questions in natural language and receive answers with source citations.
- Semantic search using PostgreSQL and pgvector.
- Background document processing using a database-backed job queue.
- AWS Bedrock integration for embeddings and answer generation.
- Mock AI provider for local development without API costs.
- REST APIs with Swagger documentation.
- Docker support for local setup and deployment.

## Tech Stack

| Component | Technology |
|---|---|
| Frontend | React, TypeScript, Vite |
| Backend | Java 17, Spring Boot |
| Database | PostgreSQL, pgvector |
| AI Models | Amazon Titan, Amazon Nova Micro |
| PDF Processing | Apache PDFBox |
| Database Migration | Flyway |
| Testing | JUnit, Testcontainers |
| Deployment | Render |

## How It Works

1. The user uploads a PDF document.
2. A background worker extracts the text and divides it into smaller chunks.
3. Text chunks are converted into vector embeddings and stored in PostgreSQL.
4. When a user asks a question, the application retrieves relevant chunks using vector similarity search.
5. The retrieved context is passed to the LLM to generate an answer with source citations.

## Architecture

    React Frontend
          |
       REST API
          |
    Spring Boot Backend
          |
    Background Job Queue
          |
    PDF Extraction & Chunking
          |
    Embedding Generation
          |
    PostgreSQL + pgvector
          |
    Context Retrieval
          |
    LLM Answer Generation

## Project Structure

    AI-Document-Assistant/
    ├── backend/             # Spring Boot application
    ├── frontend/            # React application
    ├── .github/workflows/   # CI workflows
    ├── docker-compose.yml
    ├── .env.example
    └── render.yaml

## Running Locally

### Prerequisites

- Git
- Docker and Docker Compose

### Installation

Clone the repository:

    git clone https://github.com/aryan9787/AI-Document-Assistant.git
    cd AI-Document-Assistant

Create a `.env` file using `.env.example` and configure the required environment variables.

Start the application:

    docker compose up --build

The application supports a mock AI provider, so AWS credentials are not required when running in mock mode.

## What I Learned

- Implementing a RAG pipeline from document ingestion to answer generation.
- Working with vector embeddings and similarity search.
- Implementing asynchronous background processing in Spring Boot.
- Integrating external AI services with a Java backend.
- Managing database migrations and application configuration.
- Containerizing a full-stack application using Docker.

## Future Improvements

- Support for additional document formats.
- Conversational memory for follow-up questions.
- Hybrid search using keyword and vector similarity.
- Improved evaluation of generated answers.

## Author

**Aryan Singh**

MCA | Department of Computer Science, University of Delhi

[GitHub](https://github.com/aryan9787)
