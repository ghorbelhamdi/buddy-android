---
name: documents
description: Read, convert, summarize, and create PDF, Word (.docx), Excel (.xlsx), PowerPoint (.pptx), and Markdown documents accurately using local open-source tools.
---

# Document Processing (PDF / DOCX / XLSX / PPTX)

Use this skill when reading, converting, editing, or generating office documents and PDFs.

## Reading & Converting to Markdown
- Prefer local `markitdown <file>` (or the `markitdown` MCP) to convert PDF, DOCX, XLSX, PPTX, or HTML into clean Markdown while preserving tables and headings.
- For PDFs with tricky layouts or tables, fall back to `pypdf` / `pdfplumber` / `pdftotext -layout`.

## Generating Clean Documents
- **Markdown**: keep clean heading hierarchy (`#`, `##`, `###`), concise tables, and fenced code blocks.
- **DOCX**: use `python-docx` with consistent built-in heading styles and explicit table column widths.
- **XLSX**: use `openpyxl`; keep raw data separate from summary formulas, format headers and number types clearly.
- **PDF**: render from HTML/CSS or Markdown via `weasyprint` / `pandoc` with proper page margins, typography, and print pagination rules (`break-inside: avoid`).

## Verification
- After creating or editing a file, re-open/inspect its extracted text, page count, or sheet structure to verify nothing was clipped, garbled, or truncated.
