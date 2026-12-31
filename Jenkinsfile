pipeline {
    agent {
        label 'oracle-host-agent'
    }

    environment {
        GITHUB_CREDS = credentials('github-package-creds')
    }

    stages {
        stage('Build and Verify') {
            when {
                anyOf {
                    changeRequest()
                    branch 'main'
                }
            }
            stages {
                stage('Prepare Maven Settings') {
                    steps {
                        sh 'bash ci/prepare-maven-settings.sh'
                    }
                }

                stage('Lint and Format') {
                    steps {
                        sh 'bash ci/lint-and-format.sh'
                    }
                }

                stage('Unit Tests') {
                    steps {
                        sh 'bash ci/test.sh'
                    }
                }

                stage('Integration Tests') {
                    steps {
                        sh 'bash ci/integration-test.sh'
                    }
                }

                stage('SonarQube Analysis') {
                    steps {
                        withSonarQubeEnv('SonarQube') {
                            withEnv(["SONAR_USER_HOME=${env.WORKSPACE}/.sonar"]) {
                                sh 'bash ci/sonar.sh'
                            }
                        }

                        timeout(time: 5, unit: 'MINUTES') {
                            waitForQualityGate abortPipeline: true
                        }
                    }
                }

                stage('Package Application') {
                    when {
                        branch 'main'
                    }
                    steps {
                        sh 'bash ci/package.sh'
                    }
                }

                stage('Deploy to Server') {
                    when {
                        branch 'main'
                    }
                    steps {
                        sh 'bash ci/deploy.sh'
                    }
                }
            }
            post {
                always {
                    sh 'bash ci/cleanup.sh'
                }
            }
        }
    }

    post {
        always {
            junit allowEmptyResults: true, testResults: 'target/*-reports/*.xml'
        }
        success {
            echo 'Pipeline completed successfully!'
        }
        failure {
            echo 'Pipeline failed. Check the logs.'

            mail to: 'eyad.m.sharkawy@gmail.com',
            subject: "FAILED: Job '${env.JOB_NAME}' [Build #${env.BUILD_NUMBER}]",
            body: "Your Jenkins pipeline failed on branch '${env.BRANCH_NAME}'. Check the logs at ${env.BUILD_URL}"
        }
    }
}
