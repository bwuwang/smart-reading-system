# Project Guidelines

## Code Style
- Keep changes consistent with the existing stack: Vue 3 + Vite in reading-front, Spring Boot 3.3 + Java 17 in reading-system-spring, and Python scripts in summary_model and semantic_retrieval.
- Prefer small, explicit changes over broad refactors. Preserve current module boundaries and public APIs unless the task requires a contract change.
- For frontend work, follow the existing ESM and Element Plus patterns, and route all HTTP access through reading-front/src/utils/request.js.
- For Python work, keep configuration centralized in summary_model/config.py and use the script entry points under summary_model/scripts/.
- For Java work, keep code in controller, service, repository, entity, and config layers aligned with the current Spring conventions.

## Architecture
- The frontend only talks to the Spring backend through the /api path and Vite proxy. Do not call Python model scripts directly from Vue.
- The Spring backend owns authentication, book workflows, persistence, and orchestration of AI services.
- summary_model is the standalone summary generation module. semantic_retrieval is the standalone book/chapter/section/chunk splitting and retrieval module.
- Use the existing Book -> Chapter -> Section -> Chunk model when touching semantic retrieval or any feature that depends on long-text splitting.
- Keep the checked-in model caches, checkpoints, and generated outputs as data artifacts unless a task explicitly says to modify them.

See [PROJECT_SUMMARY.md](PROJECT_SUMMARY.md), [开发文档.md](开发文档.md), [SEMANTIC_RETRIEVAL_QUICK_START.md](SEMANTIC_RETRIEVAL_QUICK_START.md), [summary_model/README.md](summary_model/README.md), and [semantic_retrieval/README.md](semantic_retrieval/README.md) for deeper domain details.

## Build and Test
- Frontend: run npm install and npm run dev or npm run build from reading-front.
- Backend: run mvn spring-boot:run from reading-system-spring, and mvn test when tests are added or changed.
- Summary model: install dependencies with pip install -r requirements.txt in summary_model, then use scripts/train.py, scripts/inference.py, and scripts/evaluate.py.
- Semantic retrieval: use the module README and demo_four_level_split.py for local verification of splitting and retrieval behavior.
- Expect environment-specific paths in application.yml and summary_model config files; update them carefully and only when the task requires it.

## Conventions
- Preserve the session and CSRF flow used by the frontend request wrapper and the backend API contract.
- Keep the /api contract stable unless a change explicitly requires an endpoint update.
- Avoid editing generated, cached, or large data folders unless the task is about data preparation or model output.
- Prefer linking to existing documentation instead of duplicating it in new instructions or comments.