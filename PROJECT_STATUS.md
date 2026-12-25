# Project status

## Changes pushed

- Added missing Electron main process, renderer controller, and browser stylesheet.
- Added npm test/check scripts for JavaScript syntax validation.
- Added a GitHub Actions workflow to run the validation on pushes and pull requests.
- Replaced inaccurate starter documentation and removed the nonfunctional private-tab menu option.

## Validation status

The automated syntax checks are configured but have not yet been run in this environment. Runtime launch, live browsing, and installer packaging still require a desktop environment with dependencies installed.

Run locally:

```bash
npm install
npm test
npm start
```
