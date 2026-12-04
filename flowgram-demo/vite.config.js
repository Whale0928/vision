import { defineConfig } from 'vite';

export default defineConfig({
  build: {
    cssCodeSplit: false,
    license: { fileName: 'dependency-licenses.md' },
    rolldownOptions: {
      output: {
        entryFileNames: 'assets/vision.js',
        assetFileNames: ({ names }) => names.some((name) => name.endsWith('.css')) ? 'assets/vision.css' : 'assets/[name]-[hash][extname]',
        postBanner: '/* Bundled dependency licenses: dependency-licenses.md. */',
      },
    },
  },
});
