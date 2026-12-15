/**
 * 应用层：用例编排与端口定义。
 *
 * <p>依赖规则：
 * <ul>
 *   <li>只依赖 Spring 基础能力，不依赖 Web、不依赖数据库驱动；</li>
 *   <li>对外暴露用例接口与出参 DTO，供 adaptor 调用；</li>
 *   <li>需要的持久化、外部服务以接口（端口）形式声明，由 infrastructure 实现。</li>
 * </ul>
 *
 * <p>当前骨架只实现了健康检查接口，业务用例按设计文档补齐。
 */
package io.github.lemnum.financelication;
