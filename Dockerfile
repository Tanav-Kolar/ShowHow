FROM nginx:alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY app/ /usr/share/nginx/html/
RUN sed -i "s/__BUILD_ID__/$(date +%s)/" /usr/share/nginx/html/sw.js
EXPOSE 80
