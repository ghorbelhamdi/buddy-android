---
name: frontend-design
description: Build distinctive, production-grade web and app UIs with strong typography, intentional color contrast, responsive layouts, and polished motion instead of generic templates.
---

# Frontend Designer

Use this skill when designing, building, or refactoring websites, dashboards, landing pages, or UI components.

## Design Direction First
Before writing code, commit to:
1. **Tone & Aesthetic**: pick one cohesive direction (editorial, minimal utility, bold brutalist, warm tactile, dark developer tool) and stay consistent.
2. **Typography**: pair a deliberate display font with a legible body font; establish a clear scale (display, heading, body, caption) and comfortable line-height (1.4–1.6 for prose).
3. **Color System**: define 1 primary accent, clean neutral surfaces, high-contrast text (WCAG AA 4.5:1 minimum for body text), and restrained semantic colors.
4. **Layout & Rhythm**: use a consistent spacing scale (4/8px grid), generous breathing room, and clear visual hierarchy rather than nested boxed cards everywhere.

## Avoid Generic Defaults
- Do not default to purple-pink gradients, identical 3-column icon cards, or generic hero copy.
- Use real structural alignment, subtle borders or elevation hierarchy, and purposeful whitespace.
- Ensure every interactive element has visible hover, focus-visible, active, and disabled states.

## Responsive & Accessible Implementation
- Build mobile-first and verify narrow (360px), tablet (768px), and desktop (1280px+) widths.
- Respect `prefers-reduced-motion` for transitions and animations.
- Use semantic HTML (`button`, `nav`, `main`, `label`), proper ARIA labels for icon buttons, and keyboard navigation support.
- Avoid layout shift by giving images, avatars, and async containers explicit aspect ratios or dimensions.
