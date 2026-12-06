const backend = {
  target: process.env.BACKEND_URL || 'http://127.0.0.1:8080',
  secure: false,
  changeOrigin: true,
};

module.exports = {
  '/api/**': backend,
  '/actuator/**': backend,
  '/.well-known/oauth-protected-resource': backend,
};
