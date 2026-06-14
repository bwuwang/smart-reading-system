<template>
  <div class="summary-container">
    <div class="summary-header">
      <h1>智能摘要生成</h1>
      <p>快速生成文本、章节或全书摘要</p>
    </div>

    <!-- 标签页 -->
    <el-tabs v-model="activeTab" class="summary-tabs">
      <!-- 文本摘要标签页 -->
      <el-tab-pane label="文本摘要" name="text">
        <div class="tab-content">
          <el-form :model="textSummaryForm" label-width="100px">
            <el-form-item label="输入文本">
              <el-input
                v-model="textSummaryForm.content"
                type="textarea"
                :rows="10"
                placeholder="输入要摘要的文本..."
              />
            </el-form-item>
            <el-form-item label="摘要长度">
              <el-slider
                v-model="textSummaryForm.maxLength"
                :min="100"
                :max="1000"
                :step="50"
              />
              <span class="length-info">{{ textSummaryForm.maxLength }}</span>
            </el-form-item>
            <el-form-item>
              <el-button
                type="primary"
                @click="generateTextSummary"
                :loading="loading"
              >
                生成摘要
              </el-button>
            </el-form-item>
          </el-form>

          <!-- 摘要结果 -->
          <div v-if="textSummaryResult" class="result-section">
            <el-divider />
            <h3>摘要结果</h3>
            <el-card class="result-card">
              <div class="result-item">
                <label>原文长度:</label>
                <span>{{ textSummaryResult.originalLength }} 字符</span>
              </div>
              <div class="result-item">
                <label>摘要长度:</label>
                <span>{{ textSummaryResult.summaryLength }} 字符</span>
              </div>
              <div class="result-item">
                <label>压缩比:</label>
                <span>{{ (textSummaryResult.compressionRatio * 100).toFixed(2) }}%</span>
              </div>
              <div class="result-item summary-text">
                <label>摘要内容:</label>
                <p>{{ textSummaryResult.summary }}</p>
              </div>
            </el-card>
          </div>
        </div>
      </el-tab-pane>

      <!-- 章节摘要标签页 -->
      <el-tab-pane label="章节摘要" name="chapter">
        <div class="tab-content">
          <el-form :model="chapterSummaryForm" label-width="100px">
            <el-form-item label="章节标题">
              <el-input
                v-model="chapterSummaryForm.title"
                placeholder="输入章节标题..."
              />
            </el-form-item>
            <el-form-item label="章节内容">
              <el-input
                v-model="chapterSummaryForm.content"
                type="textarea"
                :rows="10"
                placeholder="输入章节内容..."
              />
            </el-form-item>
            <el-form-item>
              <el-button
                type="primary"
                @click="generateChapterSummary"
                :loading="loading"
              >
                生成章节摘要
              </el-button>
            </el-form-item>
          </el-form>

          <!-- 摘要结果 -->
          <div v-if="chapterSummaryResult" class="result-section">
            <el-divider />
            <h3>章节摘要结果</h3>
            <el-card class="result-card">
              <div v-if="chapterSummaryResult.chapterTitle" class="result-item">
                <label>章节标题:</label>
                <span>{{ chapterSummaryResult.chapterTitle }}</span>
              </div>
              <div class="result-item">
                <label>关键句:</label>
                <div class="keysentences">
                  <el-tag
                    v-for="(sent, idx) in chapterSummaryResult.keysentences"
                    :key="idx"
                    class="keysentence-tag"
                  >
                    {{ sent }}
                  </el-tag>
                </div>
              </div>
              <div class="result-item summary-text">
                <label>摘要内容:</label>
                <p>{{ chapterSummaryResult.summary }}</p>
              </div>
            </el-card>
          </div>
        </div>
      </el-tab-pane>

      <!-- 分析文本标签页 -->
      <el-tab-pane label="文本分析" name="analyze">
        <div class="tab-content">
          <el-form :model="analyzeForm" label-width="100px">
            <el-form-item label="输入文本">
              <el-input
                v-model="analyzeForm.content"
                type="textarea"
                :rows="10"
                placeholder="输入要分析的文本..."
              />
            </el-form-item>
            <el-form-item>
              <el-checkbox v-model="analyzeForm.returnChunks">
                返回分块信息
              </el-checkbox>
            </el-form-item>
            <el-form-item>
              <el-button
                type="primary"
                @click="analyzeText"
                :loading="loading"
              >
                分析文本
              </el-button>
            </el-form-item>
          </el-form>

          <!-- 分析结果 -->
          <div v-if="analyzeResult" class="result-section">
            <el-divider />
            <h3>文本分析结果</h3>
            <el-card class="result-card">
              <div class="result-item">
                <label>文本长度:</label>
                <span>{{ analyzeResult.textLength }} 字符</span>
              </div>
              <div class="result-item">
                <label>关键句:</label>
                <div class="keysentences">
                  <el-tag
                    v-for="(sent, idx) in analyzeResult.keysentences"
                    :key="idx"
                    class="keysentence-tag"
                  >
                    {{ sent }}
                  </el-tag>
                </div>
              </div>
              <div class="result-item summary-text">
                <label>摘要:</label>
                <p>{{ analyzeResult.summary }}</p>
              </div>
            </el-card>
          </div>
        </div>
      </el-tab-pane>

      <!-- 摘要历史标签页 -->
      <el-tab-pane label="摘要历史" name="history">
        <div class="tab-content">
          <el-button @click="fetchSummaryHistory" :loading="loading">
            刷新历史
          </el-button>

          <el-table
            v-if="summaryHistory.length > 0"
            :data="summaryHistory"
            style="width: 100%; margin-top: 20px"
          >
            <el-table-column prop="title" label="标题" width="200" />
            <el-table-column prop="summaryType" label="类型" width="100" />
            <el-table-column prop="summaryLength" label="摘要长度" width="100" />
            <el-table-column prop="createTime" label="创建时间" width="180" />
            <el-table-column label="操作" width="150">
              <template slot-scope="scope">
                <el-button
                  size="small"
                  @click="viewSummary(scope.row)"
                >
                  查看
                </el-button>
                <el-button
                  size="small"
                  type="danger"
                  @click="deleteSummary(scope.row.id)"
                >
                  删除
                </el-button>
              </template>
            </el-table-column>
          </el-table>

          <el-empty
            v-else
            description="暂无摘要记录"
            style="margin-top: 40px"
          />
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 查看摘要对话框 -->
    <el-dialog
      :visible.sync="viewSummaryDialogVisible"
      title="查看摘要"
      width="70%"
    >
      <div v-if="viewedSummary" class="summary-detail">
        <h3>{{ viewedSummary.title }}</h3>
        <div class="detail-item">
          <label>类型:</label>
          <span>{{ viewedSummary.summaryType }}</span>
        </div>
        <div class="detail-item">
          <label>创建时间:</label>
          <span>{{ viewedSummary.createTime }}</span>
        </div>
        <div class="detail-item">
          <label>评分:</label>
          <el-rate v-model="viewedSummary.rating" />
        </div>
        <div class="detail-item">
          <label>摘要内容:</label>
          <p class="summary-text-content">{{ viewedSummary.summaryContent }}</p>
        </div>
        <div class="detail-item">
          <label>用户评论:</label>
          <el-input
            v-model="viewedSummary.userComment"
            type="textarea"
            :rows="4"
          />
        </div>
      </div>
      <span slot="footer" class="dialog-footer">
        <el-button @click="viewSummaryDialogVisible = false">取消</el-button>
        <el-button type="primary" @click="saveSummaryRating">
          保存
        </el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import request from '@/utils/request';

export default {
  name: 'Summary',
  data() {
    return {
      activeTab: 'text',
      loading: false,
      textSummaryForm: {
        content: '',
        maxLength: 512,
      },
      chapterSummaryForm: {
        title: '',
        content: '',
      },
      analyzeForm: {
        content: '',
        returnChunks: false,
      },
      textSummaryResult: null,
      chapterSummaryResult: null,
      analyzeResult: null,
      summaryHistory: [],
      viewedSummary: null,
      viewSummaryDialogVisible: false,
    };
  },
  methods: {
    /**
     * 生成文本摘要
     */
    async generateTextSummary() {
      if (!this.textSummaryForm.content.trim()) {
        this.$message.error('请输入文本内容');
        return;
      }

      this.loading = true;
      try {
        const response = await request.post('/summary/generate/text', {
          type: 'text',
          content: this.textSummaryForm.content,
          maxLength: this.textSummaryForm.maxLength,
        });

        if (response.code === 200) {
          this.textSummaryResult = response.data;
          this.$message.success('摘要生成成功');
        } else {
          this.$message.error(response.msg || '摘要生成失败');
        }
      } catch (error) {
        this.$message.error('请求失败: ' + error.message);
      } finally {
        this.loading = false;
      }
    },

    /**
     * 生成章节摘要
     */
    async generateChapterSummary() {
      if (!this.chapterSummaryForm.content.trim()) {
        this.$message.error('请输入章节内容');
        return;
      }

      this.loading = true;
      try {
        const response = await request.post('/summary/generate/chapter', {
          type: 'chapter',
          content: this.chapterSummaryForm.content,
          title: this.chapterSummaryForm.title || '未命名章节',
        });

        if (response.code === 200) {
          this.chapterSummaryResult = response.data;
          this.$message.success('章节摘要生成成功');
        } else {
          this.$message.error(response.msg || '摘要生成失败');
        }
      } catch (error) {
        this.$message.error('请求失败: ' + error.message);
      } finally {
        this.loading = false;
      }
    },

    /**
     * 分析文本
     */
    async analyzeText() {
      if (!this.analyzeForm.content.trim()) {
        this.$message.error('请输入文本内容');
        return;
      }

      this.loading = true;
      try {
        const response = await request.post('/summary/analyze', {
          type: 'analyze',
          content: this.analyzeForm.content,
          returnChunks: this.analyzeForm.returnChunks,
        });

        if (response.code === 200) {
          this.analyzeResult = response.data;
          this.$message.success('文本分析完成');
        } else {
          this.$message.error(response.msg || '分析失败');
        }
      } catch (error) {
        this.$message.error('请求失败: ' + error.message);
      } finally {
        this.loading = false;
      }
    },

    /**
     * 获取摘要历史
     */
    async fetchSummaryHistory() {
      this.loading = true;
      try {
        const response = await request.get('/summary/history');

        if (response.code === 200) {
          this.summaryHistory = response.data;
        } else {
          this.$message.error(response.msg || '获取历史失败');
        }
      } catch (error) {
        this.$message.error('请求失败: ' + error.message);
      } finally {
        this.loading = false;
      }
    },

    /**
     * 查看摘要
     */
    viewSummary(summary) {
      this.viewedSummary = { ...summary };
      this.viewSummaryDialogVisible = true;
    },

    /**
     * 保存摘要评分
     */
    async saveSummaryRating() {
      const { id, rating, userComment } = this.viewedSummary;
      try {
        const response = await request.post(
          `/summary/${id}/rate`,
          null,
          {
            params: {
              rating: rating || 0,
              comment: userComment || '',
            },
          }
        );

        if (response.code === 200) {
          this.$message.success('评分保存成功');
          this.viewSummaryDialogVisible = false;
        } else {
          this.$message.error(response.msg || '保存失败');
        }
      } catch (error) {
        this.$message.error('请求失败: ' + error.message);
      }
    },

    /**
     * 删除摘要
     */
    async deleteSummary(id) {
      this.$confirm('确定要删除该摘要吗?', '提示', {
        confirmButtonText: '确定',
        cancelButtonText: '取消',
        type: 'warning',
      })
        .then(async () => {
          try {
            const response = await request.delete(`/summary/${id}`);

            if (response.code === 200) {
              this.$message.success('摘要删除成功');
              this.fetchSummaryHistory();
            } else {
              this.$message.error(response.msg || '删除失败');
            }
          } catch (error) {
            this.$message.error('请求失败: ' + error.message);
          }
        })
        .catch(() => {});
    },
  },
  mounted() {
    this.fetchSummaryHistory();
  },
};
</script>

<style scoped>
.summary-container {
  padding: 20px;
}

.summary-header {
  text-align: center;
  margin-bottom: 30px;
}

.summary-header h1 {
  font-size: 28px;
  font-weight: bold;
  margin-bottom: 10px;
  color: #333;
}

.summary-header p {
  color: #666;
  font-size: 14px;
}

.tab-content {
  padding: 20px;
}

.result-section {
  margin-top: 20px;
}

.result-card {
  padding: 20px;
  background: #f9f9f9;
}

.result-item {
  margin-bottom: 15px;
}

.result-item label {
  font-weight: bold;
  color: #333;
  display: inline-block;
  width: 100px;
}

.result-item span {
  color: #666;
}

.result-item.summary-text p {
  margin: 10px 0 0 0;
  padding: 10px;
  background: white;
  border-radius: 4px;
  line-height: 1.6;
  color: #333;
}

.keysentences {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}

.keysentence-tag {
  font-size: 12px;
}

.length-info {
  margin-left: 20px;
  color: #666;
}

.summary-detail h3 {
  margin-bottom: 15px;
  font-size: 18px;
  color: #333;
}

.detail-item {
  margin-bottom: 15px;
}

.detail-item label {
  font-weight: bold;
  color: #333;
  display: inline-block;
  width: 80px;
}

.summary-text-content {
  background: #f9f9f9;
  padding: 10px;
  border-radius: 4px;
  line-height: 1.6;
  color: #333;
}

.dialog-footer {
  text-align: right;
}
</style>
