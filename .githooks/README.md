# Git Hooks

This directory contains Git hooks for the repository.

## How to Enable

To use these hooks, configure Git to use this directory as the hooks path:

```bash
git config core.hooksPath .githooks
```

Alternatively create a symlink:
```bash
ln -sf ../../.githooks/pre-commit .git/hooks/pre-commit
```
